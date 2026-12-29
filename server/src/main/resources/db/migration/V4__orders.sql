-- One goldsmith at a time for each item. Repairs have no item, and get their own rule when they are built.
CREATE UNIQUE INDEX assignment_one_at_a_time ON assignment (tenant_id, order_item_id)
    WHERE ended_at IS NULL AND order_item_id IS NOT NULL;

ALTER TABLE order_item
    ADD CONSTRAINT order_item_ready_has_final CHECK (status <> 'READY' OR final_calculation_id IS NOT NULL),
    ADD CONSTRAINT order_item_lock_complete CHECK (
        (locked_rate IS NULL) = (locked_rate_id IS NULL) AND (locked_rate IS NULL) = (locked_at IS NULL));

-- The owner gave the present discount, so it does not count towards the limit for staff (LLD 6.3).
ALTER TABLE order_item ADD COLUMN owners_discount boolean NOT NULL DEFAULT false;

-- Lists show the newest job first, a page at a time.
CREATE INDEX job_newest ON job (tenant_id, type, created_at DESC, id DESC);

-- Orders with unfinished work, for the overdue filter.
CREATE INDEX order_item_unfinished ON order_item (tenant_id, promised_on)
    WHERE status IN ('PENDING', 'IN_PROGRESS', 'QUALITY_CHECK');
