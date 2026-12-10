-- Review db/preflight/duplicate-enrollment-invoices.sql first.
-- Run this before V1.0.2, after V1.0.1 has created enrollment_invoice_link.
-- psql "postgresql://payment@localhost:5432/payment" -f payment-service/src/main/resources/db/preflight/reconcile-duplicate-enrollment-invoices.sql
--
-- One transaction holds invoices and payments, so a payment cannot arrive between the audit insert and the link removal.
-- Keeps one invoice linked to the enrollment. A group with payment activity keeps the invoice that has payments.
-- A group where nobody has been paid keeps the lowest invoice id. Every other invoice stays, with its payments,
-- and its original enrollment id is copied here before the column is cleared.
-- A group where more than one invoice has payments is left unchanged so the uniqueness migration still refuses it.

BEGIN;

LOCK TABLE invoices, payments IN SHARE ROW EXCLUSIVE MODE;

WITH ranked AS (
    SELECT
        i.id,
        i.enrollment_id,
        COUNT(p.id) AS payment_count,
        ROW_NUMBER() OVER (
            PARTITION BY i.enrollment_id
            ORDER BY COUNT(p.id) DESC, i.id
        ) AS keeper_rank
    FROM invoices i
    LEFT JOIN payments p ON p.invoice_id = i.id
    WHERE i.enrollment_id IS NOT NULL
    GROUP BY i.id, i.enrollment_id
),
eligible AS (
    SELECT enrollment_id
    FROM ranked
    GROUP BY enrollment_id
    HAVING COUNT(*) > 1
       AND COUNT(*) FILTER (WHERE payment_count > 0) <= 1
),
retired AS (
    SELECT r.id, r.enrollment_id
    FROM ranked r
    JOIN eligible e ON e.enrollment_id = r.enrollment_id
    WHERE r.keeper_rank > 1
),
inserted AS (
    INSERT INTO enrollment_invoice_link (invoice_id, enrollment_id, recorded_at)
    SELECT id, enrollment_id, now()
    FROM retired
    ON CONFLICT (invoice_id) DO NOTHING
    RETURNING invoice_id, enrollment_id
),
ready AS (
    SELECT invoice_id, enrollment_id FROM inserted
    UNION
    SELECT link.invoice_id, link.enrollment_id
    FROM retired r
    JOIN enrollment_invoice_link link
      ON link.invoice_id = r.id
     AND link.enrollment_id = r.enrollment_id
)
UPDATE invoices i
SET enrollment_id = NULL
FROM ready
WHERE i.id = ready.invoice_id
  AND i.enrollment_id = ready.enrollment_id;

COMMIT;
