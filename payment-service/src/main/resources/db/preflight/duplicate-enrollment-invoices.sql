-- Read-only. Run this before payment-service startup if V1.0.2 might meet existing duplicates.
-- psql "postgresql://payment@localhost:11432/payment" -f payment-service/src/main/resources/db/preflight/duplicate-enrollment-invoices.sql
SELECT i.enrollment_id, i.id, i.status, i.amount, p.id AS payment_id, p.amount AS payment_amount
FROM invoices i
LEFT JOIN payments p ON p.invoice_id = i.id
WHERE i.enrollment_id IN (
    SELECT enrollment_id
    FROM invoices
    WHERE enrollment_id IS NOT NULL
    GROUP BY enrollment_id
    HAVING COUNT(*) > 1
)
ORDER BY i.enrollment_id, i.id, p.id
