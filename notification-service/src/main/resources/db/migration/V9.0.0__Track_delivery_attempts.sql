ALTER TABLE notification_log
    ADD COLUMN attempt_count INTEGER NOT NULL DEFAULT 0;
