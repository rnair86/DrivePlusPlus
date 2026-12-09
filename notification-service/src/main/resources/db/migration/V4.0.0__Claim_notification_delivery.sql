ALTER TABLE notification_log
    ADD COLUMN provider_key UUID,
    ADD COLUMN claimed_at TIMESTAMPTZ;

UPDATE notification_log
SET provider_key = gen_random_uuid(),
    claimed_at = sent_at
WHERE provider_key IS NULL;

ALTER TABLE notification_log
    ALTER COLUMN provider_key SET NOT NULL,
    ALTER COLUMN claimed_at SET NOT NULL;

ALTER TABLE notification_log DROP CONSTRAINT notification_log_status_check;

ALTER TABLE notification_log
    ADD CONSTRAINT notification_log_status_check
        CHECK (status IN ('SENT', 'FAILED', 'SUPPRESSED_BY_PREFERENCE', 'CLAIMED', 'UNCERTAIN'));
