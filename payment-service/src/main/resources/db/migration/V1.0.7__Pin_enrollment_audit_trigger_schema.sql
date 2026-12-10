CREATE OR REPLACE FUNCTION reject_unaudited_enrollment_detach()
RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
DECLARE
    previous_enrollment uuid;
BEGIN
    IF TG_OP = 'DELETE' THEN
        previous_enrollment := OLD.enrollment_id;
    ELSIF OLD.enrollment_id IS NOT NULL AND NEW.enrollment_id IS DISTINCT FROM OLD.enrollment_id THEN
        previous_enrollment := OLD.enrollment_id;
    ELSE
        RETURN NEW;
    END IF;

    IF previous_enrollment IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM enrollment_invoice_link
        WHERE invoice_id = OLD.id
          AND enrollment_id = previous_enrollment
    ) THEN
        RAISE EXCEPTION 'enrollment link was not audited for invoice %', OLD.id;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION reject_unaudited_enrollment_truncate()
RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM invoices i
        WHERE i.enrollment_id IS NOT NULL
          AND NOT EXISTS (
              SELECT 1
              FROM enrollment_invoice_link link
              WHERE link.invoice_id = i.id
                AND link.enrollment_id = i.enrollment_id
          )
    ) THEN
        RAISE EXCEPTION 'enrollment link was not audited';
    END IF;
    RETURN NULL;
END;
$$;
