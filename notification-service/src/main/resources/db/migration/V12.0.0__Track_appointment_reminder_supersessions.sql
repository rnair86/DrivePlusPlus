ALTER TABLE notification_log
    ADD COLUMN source_occurred_at TIMESTAMPTZ;

CREATE TABLE appointment_reminder_supersessions (
    appointment_id UUID NOT NULL,
    superseded_start TIMESTAMPTZ NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (appointment_id, superseded_start, occurred_at)
);
