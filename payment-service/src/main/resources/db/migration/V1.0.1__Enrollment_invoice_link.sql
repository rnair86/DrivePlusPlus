CREATE TABLE IF NOT EXISTS enrollment_invoice_link (
    invoice_id UUID PRIMARY KEY REFERENCES invoices (id),
    enrollment_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION reject_unaudited_enrollment_detach()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.enrollment_id IS NULL AND OLD.enrollment_id IS NOT NULL THEN
        IF NOT EXISTS (
            SELECT 1
            FROM enrollment_invoice_link
            WHERE invoice_id = OLD.id
              AND enrollment_id = OLD.enrollment_id
        ) THEN
            RAISE EXCEPTION 'enrollment link was not audited for invoice %', OLD.id;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS enrollment_detach_requires_audit ON invoices;
CREATE TRIGGER enrollment_detach_requires_audit
    BEFORE UPDATE OF enrollment_id ON invoices
    FOR EACH ROW
    EXECUTE FUNCTION reject_unaudited_enrollment_detach();
