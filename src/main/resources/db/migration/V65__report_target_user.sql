ALTER TABLE foodtime.content_reports
    DROP CONSTRAINT IF EXISTS content_reports_target_type_check;

ALTER TABLE foodtime.content_reports
    ADD CONSTRAINT content_reports_target_type_check
        CHECK (target_type IN ('post', 'comment', 'message', 'user'));
