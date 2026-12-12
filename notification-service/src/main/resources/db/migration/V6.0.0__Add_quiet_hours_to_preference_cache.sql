ALTER TABLE preference_cache
    ADD COLUMN quiet_hours_start TIME,
    ADD COLUMN quiet_hours_end TIME;
