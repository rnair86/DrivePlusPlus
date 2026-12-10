LOCK TABLE invoices IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM invoices
        WHERE enrollment_id IS NOT NULL
        GROUP BY enrollment_id
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'unresolved duplicate enrollment invoices; run db/preflight/duplicate-enrollment-invoices.sql, then db/preflight/reconcile-duplicate-enrollment-invoices.sql';
    END IF;
END $$;

CREATE UNIQUE INDEX uq_invoices_enrollment_id ON invoices (enrollment_id) WHERE enrollment_id IS NOT NULL;
