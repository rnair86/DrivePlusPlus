-- Existing cache rows, including opt-outs, stay in effect as revision 0 until a revisioned event replaces them.
ALTER TABLE preference_cache ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;
