ALTER TABLE notification_log
    ADD COLUMN appointment_id UUID;

CREATE INDEX notification_log_appointment_pending_idx
    ON notification_log (appointment_id)
    WHERE status IN ('DEFERRED', 'CLAIMED');
