DELETE FROM appointment_reminder_supersessions
WHERE superseded_reminder_event_id IS NULL;

ALTER TABLE appointment_reminder_supersessions
    DROP CONSTRAINT appointment_reminder_supersessions_pkey;

ALTER TABLE appointment_reminder_supersessions
    ALTER COLUMN superseded_reminder_event_id SET NOT NULL;

ALTER TABLE appointment_reminder_supersessions
    ADD PRIMARY KEY (appointment_id, superseded_start, superseded_reminder_event_id);
