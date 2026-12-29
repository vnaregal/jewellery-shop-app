-- An issued bill may only be cancelled or credited, once and for ever. Its number is never used again (FR-INV-05).
CREATE OR REPLACE FUNCTION invoice_frozen() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status <> 'ISSUED' THEN
        RAISE EXCEPTION 'invoice % is closed', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (to_jsonb(NEW) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason']) THEN
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;

ALTER TABLE invoice ADD CONSTRAINT invoice_cancel_complete CHECK (
    (status = 'CANCELLED') = (cancelled_at IS NOT NULL)
    AND (status = 'CANCELLED') = (cancelled_by IS NOT NULL)
    AND (status = 'CANCELLED') = (cancel_reason IS NOT NULL));

-- A receipt brings money in, a refund gives it back. A reversal goes against the entry it cancels.
ALTER TABLE payment
    ADD CONSTRAINT payment_direction_fits CHECK (
        kind = 'REVERSAL' OR direction = CASE kind WHEN 'RECEIPT' THEN 1 ELSE -1 END),
    ADD CONSTRAINT payment_correction_complete CHECK (
        CASE WHEN kind = 'RECEIPT' THEN original_id IS NULL
             ELSE original_id IS NOT NULL AND reason IS NOT NULL AND approved_by IS NOT NULL END),
    ADD CONSTRAINT payment_refund_in_money CHECK (kind <> 'REFUND' OR method <> 'OLD_GOLD');

CREATE UNIQUE INDEX payment_one_reversal ON payment (tenant_id, original_id) WHERE kind = 'REVERSAL';
CREATE INDEX payment_corrections ON payment (tenant_id, original_id) WHERE original_id IS NOT NULL;

-- Lists show the newest first, a page at a time.
CREATE INDEX payment_newest ON payment (tenant_id, at DESC, id DESC);
CREATE INDEX invoice_newest ON invoice (tenant_id, issued_at DESC, id DESC);

-- The same balance as before, and whether it comes from a bill or from the estimate.
CREATE OR REPLACE VIEW job_balance WITH (security_invoker = true) AS
SELECT j.tenant_id,
       j.id AS job_id,
       COALESCE(inv.total, j.estimate_total) AS bill_total,
       COALESCE(cn.total, 0) AS credit_notes,
       j.retained_amount,
       COALESCE(p.net, 0) AS net_payments,
       COALESCE(inv.total, j.estimate_total) - COALESCE(cn.total, 0) + j.retained_amount - COALESCE(p.net, 0) AS due,
       inv.id IS NOT NULL AS billed
FROM job j
LEFT JOIN LATERAL (
    SELECT i.id, i.total FROM invoice i
    WHERE i.tenant_id = j.tenant_id AND i.job_id = j.id AND i.status = 'ISSUED') inv ON true
LEFT JOIN LATERAL (
    SELECT sum(c.total) AS total FROM credit_note c
    WHERE c.tenant_id = j.tenant_id AND c.invoice_id = inv.id) cn ON true
LEFT JOIN LATERAL (
    SELECT sum(pay.amount * pay.direction) AS net FROM payment pay
    WHERE pay.tenant_id = j.tenant_id AND pay.job_id = j.id) p ON true;
