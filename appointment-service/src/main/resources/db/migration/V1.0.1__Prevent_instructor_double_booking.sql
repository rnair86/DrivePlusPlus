-- Hold off concurrent access (including older app instances) between the
-- prerequisite check below and adding the constraints. ACCESS EXCLUSIVE from
-- the start: the later ALTERs need it anyway, and taking a weaker lock first
-- could deadlock on upgrade against an in-flight writer.
LOCK TABLE appointments IN ACCESS EXCLUSIVE MODE;

-- Install into public, never into a caller's throwaway schema: dropping a
-- schema that owns the extension would cascade-drop the overlap constraint.
CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA public;

DO $$
DECLARE
    invalid_count BIGINT;
    overlap_count BIGINT;
    invalid_ids TEXT;
    overlap_ids TEXT;
    extension_schema TEXT;
BEGIN
    SELECT n.nspname INTO extension_schema
    FROM pg_extension e
    JOIN pg_namespace n ON n.oid = e.extnamespace
    WHERE e.extname = 'btree_gist';

    IF extension_schema IS NOT NULL AND extension_schema <> 'public' THEN
        RAISE EXCEPTION 'DPP-21 prerequisites blocked: btree_gist is installed in schema %, but this migration requires public.gist_uuid_ops. Check other users of that schema, then move it with ALTER EXTENSION btree_gist SET SCHEMA public or reinstall it into public.', extension_schema;
    END IF;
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

    SELECT string_agg(id::text, ', ')
      INTO invalid_ids
      FROM (SELECT id FROM appointments WHERE end_at <= start_at ORDER BY id LIMIT 3) s;

    SELECT string_agg(pair, '; ')
      INTO overlap_ids
      FROM (SELECT a.id::text || ' / ' || b.id::text AS pair
            FROM appointments a
            JOIN appointments b
              ON a.instructor_id = b.instructor_id
             AND a.id < b.id
             AND a.status <> 'CANCELLED'
             AND b.status <> 'CANCELLED'
             AND a.start_at < b.end_at
             AND b.start_at < a.end_at
            ORDER BY a.id, b.id
            LIMIT 3) s;

    IF invalid_count > 0 OR overlap_count > 0 THEN
        RAISE EXCEPTION 'DPP-21 prerequisites blocked: % invalid interval(s) [appointment id(s): %], % overlapping non-cancelled appointment pair(s) for the same instructor [pair(s): %]. Resolve existing rows manually; nothing was rewritten.', invalid_count, invalid_ids, overlap_count, overlap_ids;
    END IF;
END $$;

ALTER TABLE appointments
    ADD CONSTRAINT appointments_valid_interval CHECK (end_at > start_at);

ALTER TABLE appointments
    ADD CONSTRAINT appointments_no_instructor_overlap
    EXCLUDE USING gist (instructor_id public.gist_uuid_ops WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status <> 'CANCELLED');
