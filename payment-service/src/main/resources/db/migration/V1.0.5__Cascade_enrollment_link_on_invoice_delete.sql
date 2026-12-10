ALTER TABLE enrollment_invoice_link
    DROP CONSTRAINT enrollment_invoice_link_invoice_id_fkey;

ALTER TABLE enrollment_invoice_link
    ADD CONSTRAINT enrollment_invoice_link_invoice_id_fkey
        FOREIGN KEY (invoice_id) REFERENCES invoices (id) ON DELETE CASCADE;
