-- Read-only. On an upgrade that has not applied V1.0.8 yet, report preserved amounts before that
-- migration installs the amount trigger. Applied migration files are not changed.
-- A fresh database has no invoices table yet, so this returns without reading billing rows.

DO $$
DECLARE
    report text;
BEGIN
    IF to_regclass('invoices') IS NULL OR to_regclass('flyway_schema_history') IS NULL THEN
        RETURN;
    END IF;
    IF EXISTS (
        SELECT 1
        FROM flyway_schema_history
        WHERE version = '1.0.8' AND success
    ) THEN
        RETURN;
    END IF;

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
        RAISE WARNING 'preserved nonpositive or non-finite billing amounts before the amount trigger: %', report;
    END IF;
END $$;
