-- Report preserved amounts that are not a positive in-range value, including NaN and Infinity.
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
        WHERE NOT (amount > 0 AND amount <= 99999999.99)
        UNION ALL
        SELECT 'payment', id, amount::text
        FROM payments
        WHERE NOT (amount > 0 AND amount <= 99999999.99)
    ) found;
    IF report IS NOT NULL THEN
        RAISE WARNING 'preserved nonpositive or non-finite billing amounts: %', report;
    END IF;
END $$;

CREATE OR REPLACE FUNCTION reject_nonpositive_billing_amount()
RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT (NEW.amount > 0 AND NEW.amount <= 99999999.99) THEN
            RAISE EXCEPTION 'billing amount must be positive';
        END IF;
    ELSIF NEW.amount IS DISTINCT FROM OLD.amount
        AND NOT (NEW.amount > 0 AND NEW.amount <= 99999999.99) THEN
        RAISE EXCEPTION 'billing amount must be positive';
    END IF;
    RETURN NEW;
END;
$$;
