CREATE EXTENSION IF NOT EXISTS btree_gist;

DO $$
DECLARE
    invalid_count BIGINT;
    overlap_count BIGINT;
BEGIN
    SELECT count(*) INTO invalid_count
    FROM appointments
    WHERE end_at <= start_at;

    SELECT count(*) INTO overlap_count
    FROM appointments a
    JOIN appointments b
      ON a.instructor_id = b.instructor_id
     AND a.id < b.id
     AND a.status <> 'CANCELLED'
     AND b.status <> 'CANCELLED'
     AND a.start_at < b.end_at
     AND b.start_at < a.end_at;

    IF invalid_count > 0 OR overlap_count > 0 THEN
        RAISE EXCEPTION 'DPP-21 prerequisites blocked: % invalid interval(s), % overlapping non-cancelled appointment pair(s) for the same instructor. Resolve existing rows manually; nothing was rewritten.', invalid_count, overlap_count;
    END IF;
END $$;

ALTER TABLE appointments
    ADD CONSTRAINT appointments_valid_interval CHECK (end_at > start_at);

ALTER TABLE appointments
    ADD CONSTRAINT appointments_no_instructor_overlap
    EXCLUDE USING gist (instructor_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status <> 'CANCELLED');
