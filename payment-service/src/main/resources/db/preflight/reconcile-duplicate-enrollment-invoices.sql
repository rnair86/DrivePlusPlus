-- Review db/preflight/duplicate-enrollment-invoices.sql first.
-- The first startup on a database that already has duplicates applies V1.0.1 and then fails on V1.0.2.
-- That failed boot is expected. Run this script, then start payment-service again.
-- psql "postgresql://payment@localhost:5432/payment" -f payment-service/src/main/resources/db/preflight/reconcile-duplicate-enrollment-invoices.sql
--
-- One transaction holds invoices and payments, so a payment cannot arrive between the audit insert and the link removal.
-- The keeper is the live invoice (PAID, then PENDING or OVERDUE, then CANCELLED), then the one with payments, then the lowest id.
-- A PAID invoice with no payment rows leaves its group unchanged so the uniqueness migration still refuses it.
-- A group where more than one invoice has payments is also left unchanged.
-- Every other invoice stays, with its payments. Its enrollment id is copied into enrollment_invoice_link before the column is cleared.
-- A retired PENDING or OVERDUE invoice with no payments is cancelled in that same update, so it is no longer billed or reminded.

CREATE TABLE IF NOT EXISTS enrollment_invoice_link (
    invoice_id UUID PRIMARY KEY REFERENCES invoices (id),
    enrollment_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

BEGIN;

LOCK TABLE invoices, payments IN SHARE ROW EXCLUSIVE MODE;

WITH ranked AS (
    SELECT
        i.id,
        i.enrollment_id,
        i.status,
        COUNT(p.id) AS payment_count,
        ROW_NUMBER() OVER (
            PARTITION BY i.enrollment_id
            ORDER BY
                CASE i.status
                    WHEN 'PAID' THEN 0
                    WHEN 'OVERDUE' THEN 1
                    WHEN 'PENDING' THEN 1
                    WHEN 'CANCELLED' THEN 2
                    ELSE 3
                END,
                COUNT(p.id) DESC,
                i.id
        ) AS keeper_rank
    FROM invoices i
    LEFT JOIN payments p ON p.invoice_id = i.id
    WHERE i.enrollment_id IS NOT NULL
    GROUP BY i.id, i.enrollment_id, i.status
),
eligible AS (
    SELECT enrollment_id
    FROM ranked
    GROUP BY enrollment_id
    HAVING COUNT(*) > 1
       AND COUNT(*) FILTER (WHERE payment_count > 0) <= 1
       AND COUNT(*) FILTER (WHERE status = 'PAID' AND payment_count = 0) = 0
),
retired AS (
    SELECT r.id, r.enrollment_id
    FROM ranked r
    JOIN eligible e ON e.enrollment_id = r.enrollment_id
    WHERE r.keeper_rank > 1
)
INSERT INTO enrollment_invoice_link (invoice_id, enrollment_id, recorded_at)
SELECT id, enrollment_id, now()
FROM retired
ON CONFLICT (invoice_id) DO NOTHING;

WITH ranked AS (
    SELECT
        i.id,
        i.enrollment_id,
        i.status,
        COUNT(p.id) AS payment_count,
        ROW_NUMBER() OVER (
            PARTITION BY i.enrollment_id
            ORDER BY
                CASE i.status
                    WHEN 'PAID' THEN 0
                    WHEN 'OVERDUE' THEN 1
                    WHEN 'PENDING' THEN 1
                    WHEN 'CANCELLED' THEN 2
                    ELSE 3
                END,
                COUNT(p.id) DESC,
                i.id
        ) AS keeper_rank
    FROM invoices i
    LEFT JOIN payments p ON p.invoice_id = i.id
    WHERE i.enrollment_id IS NOT NULL
    GROUP BY i.id, i.enrollment_id, i.status
),
eligible AS (
    SELECT enrollment_id
    FROM ranked
    GROUP BY enrollment_id
    HAVING COUNT(*) > 1
       AND COUNT(*) FILTER (WHERE payment_count > 0) <= 1
       AND COUNT(*) FILTER (WHERE status = 'PAID' AND payment_count = 0) = 0
),
retired AS (
    SELECT r.id, r.enrollment_id, r.payment_count
    FROM ranked r
    JOIN eligible e ON e.enrollment_id = r.enrollment_id
    WHERE r.keeper_rank > 1
)
UPDATE invoices i
SET
    enrollment_id = NULL,
    status = CASE
        WHEN i.status IN ('PENDING', 'OVERDUE') AND retired.payment_count = 0 THEN 'CANCELLED'
        ELSE i.status
    END
FROM retired
JOIN enrollment_invoice_link link
    ON link.invoice_id = retired.id
   AND link.enrollment_id = retired.enrollment_id
WHERE i.id = retired.id
  AND i.enrollment_id = retired.enrollment_id;

COMMIT;
