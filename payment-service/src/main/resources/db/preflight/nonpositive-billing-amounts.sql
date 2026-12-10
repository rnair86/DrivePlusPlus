-- Read-only. Startup runs this report before V1.0.9 replaces the amount trigger.
-- psql "postgresql://payment@localhost:5432/payment" -f payment-service/src/main/resources/db/preflight/nonpositive-billing-amounts.sql
-- Amounts are text so NaN is reported without a numeric conversion. The report does not change rows.
SELECT 'invoice' AS record_type, id, amount::text AS amount, enrollment_id, status, NULL::uuid AS invoice_id
FROM invoices
WHERE amount <= 0 OR amount = 'NaN'::numeric
UNION ALL
SELECT 'payment', id, amount::text, NULL::uuid, NULL::varchar, invoice_id
FROM payments
WHERE amount <= 0 OR amount = 'NaN'::numeric
