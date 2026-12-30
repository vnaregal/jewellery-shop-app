-- Search by the last part of a number, such as 0012 in INV/26-27/0012. Under row level security an index answers only
-- conditions that cannot reveal other rows. "=" on a column is one, split_part() is not, so the indexes of V6 were never used.
DROP INDEX invoice_last_part;
DROP INDEX payment_last_part;
ALTER TABLE invoice ADD COLUMN last_part text GENERATED ALWAYS AS (split_part(number, '/', 3)) STORED;
ALTER TABLE payment ADD COLUMN last_part text GENERATED ALWAYS AS (split_part(number, '/', 3)) STORED;
CREATE INDEX invoice_last_part ON invoice (tenant_id, last_part);
CREATE INDEX payment_last_part ON payment (tenant_id, last_part);

-- As in V6, without last_part: it is worked out from the number, and only after this trigger, so here it always looks changed.
CREATE OR REPLACE FUNCTION invoice_frozen() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.customer_copy IS DISTINCT FROM OLD.customer_copy THEN
        IF NEW.customer_copy = public.without_details(OLD.customer_copy) AND NEW.customer_gstin IS NULL
           AND to_jsonb(NEW) - ARRAY['last_part', 'customer_copy', 'customer_gstin']
             = to_jsonb(OLD) - ARRAY['last_part', 'customer_copy', 'customer_gstin'] THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status <> 'ISSUED' THEN
        RAISE EXCEPTION 'invoice % is closed', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (to_jsonb(NEW) - ARRAY['last_part', 'status', 'cancelled_at', 'cancelled_by', 'cancel_reason'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['last_part', 'status', 'cancelled_at', 'cancelled_by', 'cancel_reason']) THEN
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;

-- Without figures about the new column, PostgreSQL would choose a worse index until its next own round.
ANALYZE invoice, payment;
