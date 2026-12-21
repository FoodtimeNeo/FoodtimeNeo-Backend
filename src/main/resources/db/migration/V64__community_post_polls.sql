-- 社区动态投票：支持发帖附带单选投票（2~6个选项），过审后锁定投票内容，投票后不可改投。
ALTER TABLE foodtime.community_posts
    ADD COLUMN poll_locked boolean NOT NULL DEFAULT false;

UPDATE foodtime.community_posts p
SET poll_locked = true
WHERE p.status = 'approved'
   OR EXISTS (
       SELECT 1 FROM foodtime.community_post_versions v
       WHERE v.post_id = p.id AND v.payload->'post'->>'status' = 'approved'
   );

CREATE TABLE foodtime.community_post_polls (
    id UUID PRIMARY KEY,
    post_id UUID NOT NULL UNIQUE REFERENCES foodtime.community_posts(id) ON DELETE CASCADE,
    question VARCHAR(60) NOT NULL,
    allow_multiple BOOLEAN NOT NULL DEFAULT FALSE,
    total_votes INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_community_post_polls_question CHECK (char_length(btrim(question)) BETWEEN 1 AND 60),
    CONSTRAINT ck_community_post_polls_single_choice CHECK (allow_multiple = FALSE),
    CONSTRAINT ck_community_post_polls_total CHECK (total_votes >= 0)
);

CREATE TABLE foodtime.community_poll_options (
    id UUID PRIMARY KEY,
    poll_id UUID NOT NULL REFERENCES foodtime.community_post_polls(id) ON DELETE CASCADE,
    label VARCHAR(40) NOT NULL,
    sort_order INTEGER NOT NULL,
    vote_count INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT ck_community_poll_options_label CHECK (char_length(btrim(label)) BETWEEN 1 AND 40),
    CONSTRAINT ck_community_poll_options_sort CHECK (sort_order BETWEEN 0 AND 5),
    CONSTRAINT ck_community_poll_options_votes CHECK (vote_count >= 0),
    CONSTRAINT uq_community_poll_options_order UNIQUE (poll_id, sort_order),
    CONSTRAINT uq_community_poll_options_label UNIQUE (poll_id, label),
    CONSTRAINT uq_community_poll_options_pair UNIQUE (poll_id, id)
);
CREATE INDEX ix_community_poll_options_poll ON foodtime.community_poll_options (poll_id, sort_order, id);

CREATE TABLE foodtime.community_poll_votes (
    poll_id UUID NOT NULL REFERENCES foodtime.community_post_polls(id) ON DELETE CASCADE,
    option_id UUID NOT NULL,
    user_id UUID NOT NULL REFERENCES foodtime.users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_community_poll_votes PRIMARY KEY (poll_id, user_id),
    CONSTRAINT fk_community_poll_votes_option FOREIGN KEY (poll_id, option_id)
        REFERENCES foodtime.community_poll_options(poll_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_community_poll_votes_option ON foodtime.community_poll_votes (option_id);
CREATE INDEX ix_community_poll_votes_user ON foodtime.community_poll_votes (user_id);

CREATE OR REPLACE FUNCTION foodtime.community_post_snapshot(target uuid) RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT jsonb_build_object(
        'post', to_jsonb(p) - 'create_payload',
        'images', COALESCE((SELECT jsonb_agg(to_jsonb(i) ORDER BY sort_order, id)
            FROM foodtime.community_post_images i WHERE i.post_id = p.id), '[]'),
        'poll', (SELECT jsonb_build_object(
            'id', pl.id,
            'question', pl.question,
            'options', COALESCE((SELECT jsonb_agg(
                jsonb_build_object('id', o.id, 'label', o.label, 'sortOrder', o.sort_order)
                ORDER BY o.sort_order, o.id)
                FROM foodtime.community_poll_options o WHERE o.poll_id = pl.id), '[]')
        ) FROM foodtime.community_post_polls pl WHERE pl.post_id = p.id),
        'ai', COALESCE((SELECT jsonb_agg(to_jsonb(a)) FROM foodtime.ai_moderation_results a
            WHERE (a.submission_type = 'community-post' AND a.submission_id = p.id)
               OR (a.submission_type = 'community-image' AND a.submission_id IN (
                   SELECT id FROM foodtime.community_post_images WHERE post_id = p.id))), '[]'))
    FROM foodtime.community_posts p WHERE p.id = target
$$;

CREATE OR REPLACE FUNCTION foodtime.guard_editable_community_post() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE editing boolean := NEW.content_revision=OLD.content_revision+1;
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.user_id IS DISTINCT FROM OLD.user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.client_request_id IS DISTINCT FROM OLD.client_request_id
       OR NEW.repost_of_id IS DISTINCT FROM OLD.repost_of_id OR NEW.create_payload IS DISTINCT FROM OLD.create_payload THEN
        RAISE EXCEPTION 'Post identity and creation receipt are immutable' USING ERRCODE='23514';
    END IF;
    IF OLD.deleted_at IS NOT NULL AND (editing OR NEW.deleted_at IS DISTINCT FROM OLD.deleted_at OR NEW.status IS DISTINCT FROM OLD.status) THEN
        RAISE EXCEPTION 'Deleted posts cannot be edited or restored' USING ERRCODE='23514';
    END IF;
    IF OLD.poll_locked AND NOT NEW.poll_locked THEN
        RAISE EXCEPTION 'Poll lock cannot be reverted once approved' USING ERRCODE='23514';
    END IF;
    IF editing THEN
        IF NEW.status<>'pending' OR NEW.reviewed_at IS NOT NULL OR NEW.reviewed_by_user_id IS NOT NULL
           OR NEW.reviewed_by_ai_model IS NOT NULL OR NEW.review_reason IS NOT NULL OR NEW.edited_at IS NULL THEN
            RAISE EXCEPTION 'Post edit must return to unreviewed pending state' USING ERRCODE='23514';
        END IF;
    ELSE
        IF NEW.content_revision<>OLD.content_revision OR NEW.edited_at IS DISTINCT FROM OLD.edited_at
           OR NEW.title IS DISTINCT FROM OLD.title OR NEW.content IS DISTINCT FROM OLD.content OR NEW.dish_id IS DISTINCT FROM OLD.dish_id THEN
            RAISE EXCEPTION 'Content changes require a new revision' USING ERRCODE='23514';
        END IF;
        IF OLD.status<>'pending' AND NEW.status IS DISTINCT FROM OLD.status THEN
            RAISE EXCEPTION 'Final verdict cannot change without editing' USING ERRCODE='23514';
        END IF;
    END IF;
    IF NEW.status<>'pending' THEN
        NEW.review_stage='completed';
        IF NEW.reviewed_at IS NULL OR num_nonnulls(NEW.reviewed_by_user_id,NEW.reviewed_by_ai_model)<>1 THEN
            RAISE EXCEPTION 'Exactly one final reviewer is required' USING ERRCODE='23514';
        END IF;
        IF NEW.status = 'approved' THEN
            NEW.poll_locked = true;
        END IF;
    END IF;
    NEW.updated_at=statement_timestamp();
    RETURN NEW;
END;
$$;
