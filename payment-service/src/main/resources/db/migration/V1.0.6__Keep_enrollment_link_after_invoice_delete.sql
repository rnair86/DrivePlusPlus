ALTER TABLE enrollment_invoice_link
    DROP CONSTRAINT IF EXISTS enrollment_invoice_link_invoice_id_fkey;

CREATE OR REPLACE FUNCTION reject_unaudited_enrollment_truncate()
RETURNS trigger
LANGUAGE plpgsql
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

DROP TRIGGER IF EXISTS enrollment_truncate_requires_audit ON invoices;
CREATE TRIGGER enrollment_truncate_requires_audit
    BEFORE TRUNCATE ON invoices
    FOR EACH STATEMENT
    EXECUTE FUNCTION reject_unaudited_enrollment_truncate();
