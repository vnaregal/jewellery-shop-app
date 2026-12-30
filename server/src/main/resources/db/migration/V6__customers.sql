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

-- What is left of a customer's copy on a bill once the details are erased: every other value becomes null.
CREATE FUNCTION without_details(copy jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE
SET search_path = pg_catalog, pg_temp
AS $$
    SELECT coalesce(jsonb_object_agg(e.key, CASE e.key
        WHEN 'id' THEN e.value WHEN 'name' THEN to_jsonb('Hidden customer'::text) ELSE 'null'::jsonb END), '{}'::jsonb)
    FROM jsonb_each(copy) e
$$;

-- As before, and one more change is possible: erasing the customer's details, all of them and nothing else. The server's
-- account has no right to change these columns; only erase_old_details() does.
CREATE OR REPLACE FUNCTION invoice_frozen() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.customer_copy IS DISTINCT FROM OLD.customer_copy THEN
        IF NEW.customer_copy = public.without_details(OLD.customer_copy) AND NEW.customer_gstin IS NULL
           AND to_jsonb(NEW) - ARRAY['customer_copy', 'customer_gstin'] = to_jsonb(OLD) - ARRAY['customer_copy', 'customer_gstin'] THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status <> 'ISSUED' THEN
        RAISE EXCEPTION 'invoice % is closed', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (to_jsonb(NEW) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason']) THEN
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;

-- The day of an order's newest bill, credit note, payment or handover. Null when it has none.
CREATE FUNCTION newest_entry(of_shop uuid, of_job uuid) RETURNS date
LANGUAGE sql STABLE
SET search_path = public, pg_temp
AS $$
    SELECT greatest(
        (SELECT max(i.invoice_date) FROM invoice i WHERE i.tenant_id = of_shop AND i.job_id = of_job),
        (SELECT max(n.note_date) FROM credit_note n JOIN invoice i ON i.tenant_id = n.tenant_id AND i.id = n.invoice_id
         WHERE i.tenant_id = of_shop AND i.job_id = of_job),
        (SELECT max(p.business_date) FROM payment p WHERE p.tenant_id = of_shop AND p.job_id = of_job),
        (SELECT max((d.at AT TIME ZONE t.timezone)::date) FROM delivery d JOIN tenant t ON t.id = d.tenant_id
         WHERE d.tenant_id = of_shop AND d.job_id = of_job))
$$;

-- Erases the details of hidden customers in records that nobody needs for tax any more: orders of the shop of this
-- transaction whose newest entry is from "newest" or before. At most 500 orders at a time; returns those where something was
-- erased. It runs with the rights of the owner, so it checks everything itself.
CREATE FUNCTION erase_old_details(newest date) RETURNS SETOF uuid
LANGUAGE plpgsql SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    shop uuid := current_tenant();
    due uuid[];
BEGIN
    IF shop IS NULL THEN
        RAISE EXCEPTION 'details are erased for one shop at a time' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF newest IS NULL OR newest > (current_date - interval '7 years')::date THEN
        RAISE EXCEPTION 'records are kept for at least 7 years' USING ERRCODE = 'insufficient_privilege';
    END IF;
    due := ARRAY(
        SELECT j.id FROM job j
        JOIN customer c ON c.tenant_id = j.tenant_id AND c.id = j.customer_id
        WHERE j.tenant_id = shop AND c.hidden_at IS NOT NULL
          AND newest_entry(shop, j.id) <= newest
          AND (EXISTS (SELECT 1 FROM invoice i WHERE i.tenant_id = shop AND i.job_id = j.id
                       AND i.customer_copy <> without_details(i.customer_copy))
               OR EXISTS (SELECT 1 FROM credit_note n JOIN invoice i ON i.tenant_id = n.tenant_id AND i.id = n.invoice_id
                          WHERE i.tenant_id = shop AND i.job_id = j.id AND n.customer_copy <> without_details(n.customer_copy))
               OR EXISTS (SELECT 1 FROM payment p WHERE p.tenant_id = shop AND p.job_id = j.id AND p.payer_pan IS NOT NULL)
               OR EXISTS (SELECT 1 FROM delivery d WHERE d.tenant_id = shop AND d.job_id = j.id AND d.recipient <> 'Hidden'))
        ORDER BY j.id LIMIT 500 FOR UPDATE OF j);
    -- Whoever adds an entry locks the order first. One that was added while this waited for the lock is seen only now.
    due := ARRAY(SELECT d.id FROM unnest(due) AS d (id) WHERE newest_entry(shop, d.id) <= newest);
    UPDATE credit_note n SET customer_copy = without_details(n.customer_copy)
        FROM invoice i WHERE i.tenant_id = shop AND i.job_id = ANY (due) AND n.tenant_id = shop AND n.invoice_id = i.id;
    UPDATE invoice SET customer_copy = without_details(customer_copy), customer_gstin = NULL
        WHERE tenant_id = shop AND job_id = ANY (due) AND customer_copy <> without_details(customer_copy);
    UPDATE payment SET payer_pan = NULL WHERE tenant_id = shop AND job_id = ANY (due) AND payer_pan IS NOT NULL;
    UPDATE delivery SET recipient = 'Hidden' WHERE tenant_id = shop AND job_id = ANY (due) AND recipient <> 'Hidden';
    RETURN QUERY SELECT unnest(due);
END $$;
REVOKE ALL ON FUNCTION without_details(jsonb), newest_entry(uuid, uuid), erase_old_details(date), invoice_frozen() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION erase_old_details(date) TO jewel_app;
