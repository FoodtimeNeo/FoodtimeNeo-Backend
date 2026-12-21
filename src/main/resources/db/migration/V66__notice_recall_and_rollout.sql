ALTER TABLE foodtime.notices
    ADD COLUMN recalled_at TIMESTAMPTZ,
    ADD COLUMN rollout_batch_size INTEGER,
    ADD COLUMN rollout_interval_ms INTEGER,
    ADD COLUMN rollout_total_targets INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN rollout_dispatched_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN rollout_cursor_user_id UUID,
    ADD COLUMN rollout_next_at TIMESTAMPTZ,
    ADD COLUMN rollout_completed_at TIMESTAMPTZ;

UPDATE foodtime.notices
SET rollout_completed_at = published_at
WHERE published AND publication_announced;

CREATE INDEX ix_notices_rollout_pending
    ON foodtime.notices (published_at, seq)
    WHERE published AND recalled_at IS NULL AND rollout_completed_at IS NULL;

CREATE INDEX ix_notices_recalled
    ON foodtime.notices (recalled_at)
    WHERE recalled_at IS NOT NULL;
