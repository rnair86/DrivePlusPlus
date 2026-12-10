CREATE TABLE enrollment_invoice_link (
    invoice_id UUID PRIMARY KEY REFERENCES invoices (id),
    enrollment_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
