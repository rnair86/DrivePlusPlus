ALTER TABLE notification_log
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN template_values TEXT,
    ADD COLUMN relevant_until TIMESTAMPTZ;

ALTER TABLE notification_log DROP CONSTRAINT notification_log_status_check;

ALTER TABLE notification_log
    ADD CONSTRAINT notification_log_status_check
        CHECK (status IN ('SENT', 'FAILED', 'SUPPRESSED_BY_PREFERENCE', 'CLAIMED', 'UNCERTAIN', 'DEFERRED', 'EXPIRED'));

CREATE INDEX notification_log_deferred_idx
    ON notification_log (next_attempt_at)
    WHERE status = 'DEFERRED';
