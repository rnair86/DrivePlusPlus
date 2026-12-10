-- New invoice and payment amounts must be positive. An existing nonpositive amount is left
-- unchanged so status and reminder updates can still run. See db/preflight/nonpositive-billing-amounts.sql.

CREATE OR REPLACE FUNCTION reject_nonpositive_billing_amount()
RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.amount <= 0 THEN
            RAISE EXCEPTION 'billing amount must be positive';
        END IF;
    ELSIF NEW.amount IS DISTINCT FROM OLD.amount AND NEW.amount <= 0 THEN
        RAISE EXCEPTION 'billing amount must be positive';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS invoices_reject_nonpositive_amount ON invoices;
CREATE TRIGGER invoices_reject_nonpositive_amount
    BEFORE INSERT OR UPDATE OF amount ON invoices
    FOR EACH ROW
    EXECUTE FUNCTION reject_nonpositive_billing_amount();

DROP TRIGGER IF EXISTS payments_reject_nonpositive_amount ON payments;
CREATE TRIGGER payments_reject_nonpositive_amount
    BEFORE INSERT OR UPDATE OF amount ON payments
    FOR EACH ROW
    EXECUTE FUNCTION reject_nonpositive_billing_amount();
