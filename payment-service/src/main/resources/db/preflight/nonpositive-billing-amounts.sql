-- Read-only. Run this before payment-service startup if V1.0.8 might meet existing nonpositive amounts.
-- psql "postgresql://payment@localhost:5432/payment" -f payment-service/src/main/resources/db/preflight/nonpositive-billing-amounts.sql
-- The report does not update or delete billing rows. Historical amounts stay as they are.
SELECT 'invoice' AS record_type, id, amount, enrollment_id, status, NULL::uuid AS invoice_id
FROM invoices
WHERE amount <= 0
UNION ALL
SELECT 'payment', id, amount, NULL::uuid, NULL::varchar, invoice_id
FROM payments
WHERE amount <= 0
