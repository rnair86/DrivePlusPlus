-- Read-only. Amounts are text so NaN and Infinity are reported without a numeric conversion.
-- psql "postgresql://payment@localhost:11432/payment" -f payment-service/src/main/resources/db/preflight/nonpositive-billing-amounts.sql
-- The report does not update or delete billing rows.
SELECT 'invoice' AS record_type, id, amount::text AS amount, enrollment_id, status, NULL::uuid AS invoice_id
FROM invoices
WHERE NOT (amount > 0 AND amount <= 99999999.99)
UNION ALL
SELECT 'payment', id, amount::text, NULL::uuid, NULL::varchar, invoice_id
FROM payments
WHERE NOT (amount > 0 AND amount <= 99999999.99)
