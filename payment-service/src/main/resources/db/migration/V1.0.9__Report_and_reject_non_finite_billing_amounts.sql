-- Report preserved nonpositive and NaN amounts before the trigger starts rejecting NaN.
-- Rows are not updated or deleted. An unchanged historical amount can still change status.

DO $$
DECLARE
    report text;
BEGIN
    SELECT string_agg(kind || ' ' || id::text || ' amount=' || amount_text, ', ' ORDER BY kind, id::text)
    INTO report
    FROM (
        SELECT 'invoice' AS kind, id, amount::text AS amount_text
        FROM invoices
        WHERE amount <= 0 OR amount = 'NaN'::numeric
        UNION ALL
        SELECT 'payment', id, amount::text
        FROM payments
        WHERE amount <= 0 OR amount = 'NaN'::numeric
    ) found;
    IF report IS NOT NULL THEN
        RAISE WARNING 'preserved nonpositive or NaN billing amounts: %', report;
    END IF;
END $$;

CREATE OR REPLACE FUNCTION reject_nonpositive_billing_amount()
RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.amount = 'NaN'::numeric OR NEW.amount <= 0 THEN
            RAISE EXCEPTION 'billing amount must be positive';
        END IF;
    ELSIF NEW.amount IS DISTINCT FROM OLD.amount
        AND (NEW.amount = 'NaN'::numeric OR NEW.amount <= 0) THEN
        RAISE EXCEPTION 'billing amount must be positive';
    END IF;
    RETURN NEW;
END;
$$;
