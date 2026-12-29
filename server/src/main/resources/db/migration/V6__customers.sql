-- A record that was merged points to another one. A hidden one holds nothing personal any more (FR-CUS-03, 04).
ALTER TABLE customer ADD CONSTRAINT customer_not_into_itself CHECK (merged_into_id <> id);
ALTER TABLE customer ADD CONSTRAINT customer_hidden_is_empty CHECK (hidden_at IS NULL OR num_nonnulls(
    mobile, address, delivery_address, state_code, email, pan, gstin, message_consent_at) = 0);
CREATE INDEX customer_merged ON customer (tenant_id, merged_into_id) WHERE merged_into_id IS NOT NULL;

-- Orders that may need a new bill. Only few bills are ever cancelled.
CREATE INDEX invoice_not_active ON invoice (tenant_id, job_id) WHERE status <> 'ISSUED';

-- Search by the last part of a number, such as 0012 in INV/26-27/0012.
CREATE INDEX invoice_last_part ON invoice (tenant_id, split_part(number, '/', 3));
CREATE INDEX payment_last_part ON payment (tenant_id, split_part(number, '/', 3));
