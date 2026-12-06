-- Existing rows start at revision 1; each explicit write advances it by one.
ALTER TABLE notification_preferences ADD COLUMN revision BIGINT NOT NULL DEFAULT 1;
