ALTER TABLE notification_log
    ADD COLUMN test_id UUID;

CREATE INDEX notification_log_test_pending_idx
    ON notification_log (test_id)
    WHERE status IN ('DEFERRED', 'CLAIMED');

CREATE TABLE test_reminder_supersessions (
    test_id UUID NOT NULL,
    superseded_start TIMESTAMPTZ NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    superseded_reminder_event_id UUID NOT NULL,
    PRIMARY KEY (test_id, superseded_start, superseded_reminder_event_id)
);
