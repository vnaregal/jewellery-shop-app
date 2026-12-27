-- Jewellery Shop App: V1 schema. Source: LLD 1.0 Appendix A, SRS 2.6 section 6.
-- Money numeric(14,2), weight numeric(12,3), rate numeric(14,2), percent numeric(5,2). No floating point.
-- Shop tables: primary key (tenant_id, id); every link between shop tables includes tenant_id.
-- uuidv7() is only a fallback default; the server makes the IDs.

-- ===================== Platform tables (no shop rule) =====================

CREATE TABLE plan (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    name          text NOT NULL UNIQUE,
    monthly_price numeric(14,2) NOT NULL CHECK (monthly_price >= 0),
    active        boolean NOT NULL DEFAULT true
);

CREATE TABLE tenant (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    name       text NOT NULL,
    status     text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'BLOCKED')),
    is_demo    boolean NOT NULL DEFAULT false,
    timezone   text NOT NULL DEFAULT 'Asia/Kolkata',
    currency   char(3) NOT NULL DEFAULT 'INR',
    created_at timestamptz NOT NULL DEFAULT now(),
    version    int NOT NULL DEFAULT 0
);

CREATE TABLE subscription (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    tenant_id   uuid NOT NULL REFERENCES tenant (id),
    plan_id     uuid NOT NULL REFERENCES plan (id),
    starts_on   date NOT NULL,
    ends_on     date NOT NULL CHECK (ends_on >= starts_on),
    recorded_by uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE app_user (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    mobile            text NOT NULL UNIQUE,
    is_platform_admin boolean NOT NULL DEFAULT false,
    created_at        timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE device (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    app_user_id    uuid NOT NULL REFERENCES app_user (id),
    phone_key_hash bytea NOT NULL UNIQUE,
    pin_hash       text NOT NULL,
    pin_fails      smallint NOT NULL DEFAULT 0,
    otp_verified_at timestamptz NOT NULL DEFAULT now(),
    last_used_at   timestamptz NOT NULL DEFAULT now(),
    revoked_at     timestamptz,
    platform       text NOT NULL CHECK (platform IN ('ANDROID', 'IOS')),
    model          text
);

CREATE TABLE otp_request (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    mobile           text NOT NULL,
    app_user_id      uuid REFERENCES app_user (id),
    otp_hash         bytea,
    install_id       text NOT NULL,
    ip               inet,
    tries            smallint NOT NULL DEFAULT 0,
    created_at       timestamptz NOT NULL DEFAULT now(),
    expires_at       timestamptz NOT NULL,
    used_at          timestamptz,
    setup_token_hash bytea UNIQUE,
    setup_used_at    timestamptz,
    sms_status       text NOT NULL DEFAULT 'NOT_SENT' CHECK (sms_status IN ('NOT_SENT', 'SENT', 'FAILED'))
);

CREATE TABLE sign_in_log (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at          timestamptz NOT NULL DEFAULT now(),
    app_user_id uuid,
    tenant_id   uuid,
    device_id   uuid,
    event       text NOT NULL,
    ip          inet
);

CREATE TABLE platform_audit (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at          timestamptz NOT NULL DEFAULT now(),
    app_user_id uuid NOT NULL REFERENCES app_user (id),
    tenant_id   uuid REFERENCES tenant (id),
    action      text NOT NULL,
    old_value   jsonb,
    new_value   jsonb,
    reason      text
);

-- ===================== Shop setup =====================

CREATE TABLE membership (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    app_user_id   uuid NOT NULL REFERENCES app_user (id),
    name          text NOT NULL,
    role          text NOT NULL CHECK (role IN ('OWNER', 'STAFF', 'GOLDSMITH')),
    active        boolean NOT NULL DEFAULT true,
    signed_out_at timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    version       int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, app_user_id)
);

-- session is a platform table, but its shop link is a normal composite link.
CREATE TABLE session (
    id               uuid PRIMARY KEY DEFAULT uuidv7(),
    token_hash       bytea NOT NULL UNIQUE,
    device_id        uuid NOT NULL REFERENCES device (id),
    tenant_id        uuid,
    membership_id    uuid,
    as_platform_admin boolean NOT NULL DEFAULT false,
    created_at       timestamptz NOT NULL DEFAULT now(),
    token_issued_at  timestamptz NOT NULL DEFAULT now(),
    last_seen_at     timestamptz NOT NULL DEFAULT now(),
    ended_at         timestamptz,
    FOREIGN KEY (tenant_id, membership_id) REFERENCES membership (tenant_id, id),
    CHECK ((tenant_id IS NULL) = (membership_id IS NULL))
);

CREATE TABLE shop_settings (
    tenant_id             uuid PRIMARY KEY REFERENCES tenant (id),
    legal_name            text NOT NULL,
    address               text NOT NULL,
    state_code            char(2) NOT NULL,
    phone                 text NOT NULL,
    email                 text,
    gstin                 char(15),
    pan                   char(10),
    upi_id                text,
    bill_terms            text[] NOT NULL DEFAULT '{}' CHECK (cardinality(bill_terms) <= 5),
    bill_prefix           text NOT NULL CHECK (bill_prefix ~ '^[A-Za-z0-9]{1,3}$'),
    due_days              smallint NOT NULL DEFAULT 0 CHECK (due_days >= 0),
    invoice_cancel_days   smallint NOT NULL DEFAULT 1 CHECK (invoice_cancel_days >= 0),
    repair_sac            text,
    staff_discount_limit  numeric(14,2) NOT NULL DEFAULT 0 CHECK (staff_discount_limit >= 0),
    staff_can_enter_rates boolean NOT NULL DEFAULT false,
    staff_can_view_reports boolean NOT NULL DEFAULT false,
    staff_can_change_charges boolean NOT NULL DEFAULT false,
    cash_limit            numeric(14,2) NOT NULL DEFAULT 200000 CHECK (cash_limit >= 0),
    cash_limit_action     text NOT NULL DEFAULT 'BLOCK' CHECK (cash_limit_action IN ('WARN', 'BLOCK')),
    pan_limit             numeric(14,2) NOT NULL DEFAULT 200000 CHECK (pan_limit >= 0),
    late_sale_days        smallint NOT NULL DEFAULT 0 CHECK (late_sale_days >= 0),
    version               int NOT NULL DEFAULT 0
);

CREATE TABLE carat (
    tenant_id  uuid NOT NULL REFERENCES tenant (id),
    id         uuid NOT NULL DEFAULT uuidv7(),
    metal      text NOT NULL DEFAULT 'GOLD' CHECK (metal IN ('GOLD', 'SILVER', 'PLATINUM')),
    code       text NOT NULL,
    fineness   numeric(4,1) NOT NULL CHECK (fineness > 0 AND fineness <= 999.9),
    sort_order smallint NOT NULL DEFAULT 0,
    active     boolean NOT NULL DEFAULT true,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, metal, code)
);

CREATE TABLE category (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    name_en       text NOT NULL,
    name_kn       text,
    hsn           text,
    wastage_type  text NOT NULL DEFAULT 'PERCENT' CHECK (wastage_type IN ('PERCENT', 'GRAMS')),
    wastage_value numeric(12,3) NOT NULL DEFAULT 0 CHECK (wastage_value >= 0),
    making_rate   numeric(14,2) NOT NULL DEFAULT 0 CHECK (making_rate >= 0),
    min_making    numeric(14,2) NOT NULL DEFAULT 0 CHECK (min_making >= 0),
    active        boolean NOT NULL DEFAULT true,
    version       int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, name_en)
);

CREATE TABLE tax_rule (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    work_type      text NOT NULL CHECK (work_type IN ('JEWELLERY', 'REPAIR')),
    component      text NOT NULL CHECK (component IN ('METAL', 'MAKING', 'STONE', 'HALLMARK', 'OTHER', 'LABOUR', 'PARTS')),
    gst_rate       numeric(5,2) NOT NULL CHECK (gst_rate BETWEEN 0 AND 100),
    effective_from date NOT NULL,
    PRIMARY KEY (tenant_id, id)
);

CREATE TABLE daily_rate (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    carat_id      uuid NOT NULL,
    business_date date NOT NULL,
    rate          numeric(14,2) NOT NULL CHECK (rate > 0),
    entered_by    uuid NOT NULL,
    entered_at    timestamptz NOT NULL DEFAULT now(),
    late_reason   text,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, carat_id) REFERENCES carat (tenant_id, id),
    FOREIGN KEY (tenant_id, entered_by) REFERENCES membership (tenant_id, id)
);
CREATE INDEX daily_rate_lookup ON daily_rate (tenant_id, carat_id, business_date, entered_at DESC);

CREATE TABLE number_series (
    tenant_id uuid NOT NULL REFERENCES tenant (id),
    doc_type  text NOT NULL CHECK (doc_type IN ('ORDER', 'REPAIR', 'SALE', 'INVOICE', 'CREDIT_NOTE', 'RECEIPT', 'REFUND')),
    period    text NOT NULL,
    last_no   int NOT NULL CHECK (last_no >= 0),
    PRIMARY KEY (tenant_id, doc_type, period)
);

-- ===================== Work =====================

CREATE TABLE customer (
    tenant_id          uuid NOT NULL REFERENCES tenant (id),
    id                 uuid NOT NULL DEFAULT uuidv7(),
    name               text NOT NULL,
    mobile             text,
    address            text,
    delivery_address   text,
    state_code         char(2),
    email              text,
    pan                char(10),
    gstin              char(15),
    message_consent_at timestamptz,
    merged_into_id     uuid,
    hidden_at          timestamptz,
    created_by         uuid NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    version            int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, merged_into_id) REFERENCES customer (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES membership (tenant_id, id)
);
CREATE INDEX customer_search ON customer (tenant_id, lower(name));
CREATE INDEX customer_mobile ON customer (tenant_id, mobile);

CREATE TABLE job (
    tenant_id       uuid NOT NULL REFERENCES tenant (id),
    id              uuid NOT NULL DEFAULT uuidv7(),
    type            text NOT NULL CHECK (type IN ('ORDER', 'REPAIR', 'SALE')),
    number          text,
    customer_id     uuid NOT NULL,
    status          text NOT NULL,
    estimate_total  numeric(14,2) NOT NULL DEFAULT 0,
    retained_amount numeric(14,2) NOT NULL DEFAULT 0 CHECK (retained_amount >= 0),
    business_date   date NOT NULL,
    booked_at       timestamptz,
    closed_at       timestamptz,
    status_reason   text,
    late_reason     text,
    created_by      uuid NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    version         int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES membership (tenant_id, id),
    CHECK (CASE type
        WHEN 'ORDER'  THEN status IN ('DRAFT', 'BOOKED', 'IN_PROGRESS', 'READY', 'DELIVERED', 'CANCELLED')
        WHEN 'REPAIR' THEN status IN ('RECEIVED', 'IN_PROGRESS', 'READY', 'DELIVERED', 'CANCELLED', 'RETURNED')
        WHEN 'SALE'   THEN status IN ('OPEN', 'DELIVERED', 'CANCELLED')
    END)
);
CREATE INDEX job_by_customer ON job (tenant_id, customer_id);
CREATE INDEX job_by_status ON job (tenant_id, type, status);

CREATE TABLE price_calculation (
    tenant_id       uuid NOT NULL REFERENCES tenant (id),
    id              uuid NOT NULL DEFAULT uuidv7(),
    job_id          uuid NOT NULL,
    purpose         text NOT NULL CHECK (purpose IN ('ESTIMATE', 'FINAL', 'SALE', 'REPAIR', 'CHECKING_CHARGE')),
    engine_version  smallint NOT NULL,
    rate_id         uuid,
    rate            numeric(14,2),
    gross_weight    numeric(12,3) CHECK (gross_weight >= 0),
    stone_weight    numeric(12,3) NOT NULL DEFAULT 0 CHECK (stone_weight >= 0),
    other_weight    numeric(12,3) NOT NULL DEFAULT 0 CHECK (other_weight >= 0),
    net_weight      numeric(12,3) NOT NULL DEFAULT 0 CHECK (net_weight >= 0),
    wastage_type    text CHECK (wastage_type IN ('PERCENT', 'GRAMS')),
    wastage_value   numeric(12,3) NOT NULL DEFAULT 0,
    wastage_weight  numeric(12,3) NOT NULL DEFAULT 0 CHECK (wastage_weight >= 0),
    making_rate     numeric(14,2) NOT NULL DEFAULT 0,
    min_making      numeric(14,2) NOT NULL DEFAULT 0,
    metal_value     numeric(14,2) NOT NULL DEFAULT 0,
    wastage_amount  numeric(14,2) NOT NULL DEFAULT 0,
    making_charge   numeric(14,2) NOT NULL DEFAULT 0,
    labour_charge   numeric(14,2) NOT NULL DEFAULT 0,
    stone_value     numeric(14,2) NOT NULL DEFAULT 0,
    parts_value     numeric(14,2) NOT NULL DEFAULT 0,
    hallmark_charge numeric(14,2) NOT NULL DEFAULT 0,
    other_charge    numeric(14,2) NOT NULL DEFAULT 0,
    discount_type   text CHECK (discount_type IN ('AMOUNT', 'PERCENT')),
    discount_input  numeric(14,2) NOT NULL DEFAULT 0,
    discount        numeric(14,2) NOT NULL DEFAULT 0,
    subtotal        numeric(14,2) NOT NULL,
    tax_groups      jsonb NOT NULL DEFAULT '[]',
    cgst            numeric(14,2) NOT NULL DEFAULT 0,
    sgst            numeric(14,2) NOT NULL DEFAULT 0,
    total           numeric(14,2) NOT NULL,
    change_reason   text,
    created_by      uuid NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, rate_id) REFERENCES daily_rate (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES membership (tenant_id, id)
);

CREATE TABLE stone_line (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    calculation_id uuid NOT NULL,
    line_no        smallint NOT NULL,
    name           text NOT NULL,
    pieces         int,
    weight         numeric(12,3),
    weight_unit    text NOT NULL DEFAULT 'GRAM' CHECK (weight_unit IN ('GRAM', 'CARAT')),
    value          numeric(14,2) NOT NULL,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, calculation_id) REFERENCES price_calculation (tenant_id, id)
);

CREATE TABLE order_item (
    tenant_id              uuid NOT NULL REFERENCES tenant (id),
    id                     uuid NOT NULL DEFAULT uuidv7(),
    job_id                 uuid NOT NULL,
    line_no                smallint NOT NULL,
    category_id            uuid NOT NULL,
    carat_id               uuid NOT NULL,
    description            text NOT NULL,
    design_notes           text,
    promised_on            date,
    status                 text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'IN_PROGRESS', 'QUALITY_CHECK', 'READY', 'CANCELLED')),
    locked_rate            numeric(14,2) CHECK (locked_rate > 0),
    locked_rate_id         uuid,
    locked_at              timestamptz,
    current_calculation_id uuid,
    final_calculation_id   uuid,
    huid                   text CHECK (huid ~ '^[A-Za-z0-9]{6}$'),
    cancel_reason          text,
    version                int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, job_id, line_no),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, category_id) REFERENCES category (tenant_id, id),
    FOREIGN KEY (tenant_id, carat_id) REFERENCES carat (tenant_id, id),
    FOREIGN KEY (tenant_id, locked_rate_id) REFERENCES daily_rate (tenant_id, id),
    FOREIGN KEY (tenant_id, current_calculation_id) REFERENCES price_calculation (tenant_id, id),
    FOREIGN KEY (tenant_id, final_calculation_id) REFERENCES price_calculation (tenant_id, id)
);

CREATE TABLE estimate_version (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    order_item_id  uuid NOT NULL,
    version_no     smallint NOT NULL,
    calculation_id uuid NOT NULL,
    reason         text,
    created_by     uuid NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, order_item_id, version_no),
    FOREIGN KEY (tenant_id, order_item_id) REFERENCES order_item (tenant_id, id),
    FOREIGN KEY (tenant_id, calculation_id) REFERENCES price_calculation (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES membership (tenant_id, id)
);

CREATE TABLE repair (
    tenant_id              uuid NOT NULL REFERENCES tenant (id),
    job_id                 uuid NOT NULL,
    category_id            uuid NOT NULL,
    carat_id               uuid NOT NULL,
    bill_name              text,
    problem                text NOT NULL,
    marks                  text,
    accessories            text,
    intake_weight          numeric(12,3) NOT NULL CHECK (intake_weight >= 0),
    promised_on            date,
    current_calculation_id uuid,
    agreed_calculation_id  uuid,
    agreed_at              timestamptz,
    agreed_by              uuid,
    agreed_how             text CHECK (agreed_how IN ('AT_COUNTER', 'PHONE', 'MESSAGE')),
    locked_rate            numeric(14,2) CHECK (locked_rate > 0),
    locked_rate_id         uuid,
    first_agreed_on        date,
    done_at                timestamptz,
    final_weight           numeric(12,3) CHECK (final_weight >= 0),
    weight_reason          text,
    version                int NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, job_id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, category_id) REFERENCES category (tenant_id, id),
    FOREIGN KEY (tenant_id, carat_id) REFERENCES carat (tenant_id, id),
    FOREIGN KEY (tenant_id, current_calculation_id) REFERENCES price_calculation (tenant_id, id),
    FOREIGN KEY (tenant_id, agreed_calculation_id) REFERENCES price_calculation (tenant_id, id),
    FOREIGN KEY (tenant_id, agreed_by) REFERENCES membership (tenant_id, id),
    FOREIGN KEY (tenant_id, locked_rate_id) REFERENCES daily_rate (tenant_id, id)
);

CREATE TABLE repair_material (
    tenant_id   uuid NOT NULL REFERENCES tenant (id),
    id          uuid NOT NULL DEFAULT uuidv7(),
    job_id      uuid NOT NULL,
    kind        text NOT NULL CHECK (kind IN ('GOLD', 'STONE', 'PART')),
    direction   text NOT NULL CHECK (direction IN ('ADDED', 'REMOVED')),
    weight      numeric(12,3) CHECK (weight >= 0),
    pieces      int CHECK (pieces >= 0),
    reason      text NOT NULL,
    recorded_by uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES repair (tenant_id, job_id),
    FOREIGN KEY (tenant_id, recorded_by) REFERENCES membership (tenant_id, id)
);

CREATE TABLE sale_item (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    job_id         uuid NOT NULL,
    line_no        smallint NOT NULL,
    category_id    uuid NOT NULL,
    carat_id       uuid NOT NULL,
    description    text NOT NULL,
    tag_no         text,
    huid           text CHECK (huid ~ '^[A-Za-z0-9]{6}$'),
    rate           numeric(14,2) NOT NULL CHECK (rate > 0),
    rate_id        uuid NOT NULL,
    calculation_id uuid NOT NULL,
    removed_at     timestamptz,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, category_id) REFERENCES category (tenant_id, id),
    FOREIGN KEY (tenant_id, carat_id) REFERENCES carat (tenant_id, id),
    FOREIGN KEY (tenant_id, rate_id) REFERENCES daily_rate (tenant_id, id),
    FOREIGN KEY (tenant_id, calculation_id) REFERENCES price_calculation (tenant_id, id)
);

CREATE TABLE assignment (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    job_id        uuid NOT NULL,
    order_item_id uuid,
    goldsmith_id  uuid NOT NULL,
    assigned_by   uuid NOT NULL,
    assigned_at   timestamptz NOT NULL DEFAULT now(),
    ended_at      timestamptz,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, order_item_id) REFERENCES order_item (tenant_id, id),
    FOREIGN KEY (tenant_id, goldsmith_id) REFERENCES membership (tenant_id, id),
    FOREIGN KEY (tenant_id, assigned_by) REFERENCES membership (tenant_id, id)
);
CREATE INDEX assignment_by_goldsmith ON assignment (tenant_id, goldsmith_id) WHERE ended_at IS NULL;

CREATE TABLE progress_event (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    job_id        uuid NOT NULL,
    order_item_id uuid,
    old_status    text,
    new_status    text NOT NULL,
    note          text,
    by_member     uuid NOT NULL,
    at            timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, order_item_id) REFERENCES order_item (tenant_id, id),
    FOREIGN KEY (tenant_id, by_member) REFERENCES membership (tenant_id, id)
);

CREATE TABLE delivery (
    tenant_id          uuid NOT NULL REFERENCES tenant (id),
    job_id             uuid NOT NULL,
    kind               text NOT NULL CHECK (kind IN ('DELIVERED', 'RETURNED')),
    recipient          text NOT NULL,
    return_weight      numeric(12,3) CHECK (return_weight >= 0),
    weight_reason      text,
    credit_amount      numeric(14,2) NOT NULL DEFAULT 0 CHECK (credit_amount >= 0),
    credit_approved_by uuid,
    by_member          uuid NOT NULL,
    at                 timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, job_id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, credit_approved_by) REFERENCES membership (tenant_id, id),
    FOREIGN KEY (tenant_id, by_member) REFERENCES membership (tenant_id, id)
);

-- ===================== Money =====================

CREATE TABLE invoice (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    job_id         uuid NOT NULL,
    number         text NOT NULL CHECK (char_length(number) <= 16),
    financial_year text NOT NULL,
    invoice_date   date NOT NULL,
    due_date       date NOT NULL,
    title          text NOT NULL CHECK (title IN ('TAX_INVOICE', 'INVOICE')),
    shop_copy      jsonb NOT NULL,
    customer_copy  jsonb NOT NULL,
    customer_gstin char(15),
    place_of_supply char(2) NOT NULL,
    reverse_charge boolean NOT NULL DEFAULT false,
    taxable_value  numeric(14,2) NOT NULL,
    cgst           numeric(14,2) NOT NULL,
    sgst           numeric(14,2) NOT NULL,
    round_off      numeric(4,2) NOT NULL,
    total          numeric(14,2) NOT NULL,
    replaces_id    uuid,
    issued_by      uuid NOT NULL,
    issued_at      timestamptz NOT NULL DEFAULT now(),
    status         text NOT NULL DEFAULT 'ISSUED' CHECK (status IN ('ISSUED', 'CANCELLED', 'CREDITED')),
    cancelled_at   timestamptz,
    cancelled_by   uuid,
    cancel_reason  text,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, number),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, replaces_id) REFERENCES invoice (tenant_id, id),
    FOREIGN KEY (tenant_id, issued_by) REFERENCES membership (tenant_id, id),
    FOREIGN KEY (tenant_id, cancelled_by) REFERENCES membership (tenant_id, id)
);
CREATE INDEX invoice_by_job ON invoice (tenant_id, job_id);

CREATE TABLE invoice_line (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    invoice_id     uuid NOT NULL,
    line_no        smallint NOT NULL,
    calculation_id uuid NOT NULL,
    hsn_sac        text,
    description    text NOT NULL,
    quantity       smallint NOT NULL DEFAULT 1,
    details        jsonb NOT NULL,
    discount       numeric(14,2) NOT NULL DEFAULT 0,
    gst_rate       numeric(5,2) NOT NULL CHECK (gst_rate BETWEEN 0 AND 100),
    taxable_value  numeric(14,2) NOT NULL,
    cgst           numeric(14,2) NOT NULL,
    sgst           numeric(14,2) NOT NULL,
    total          numeric(14,2) NOT NULL,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, invoice_id) REFERENCES invoice (tenant_id, id),
    FOREIGN KEY (tenant_id, calculation_id) REFERENCES price_calculation (tenant_id, id)
);

CREATE TABLE credit_note (
    tenant_id      uuid NOT NULL REFERENCES tenant (id),
    id             uuid NOT NULL DEFAULT uuidv7(),
    invoice_id     uuid NOT NULL,
    number         text NOT NULL CHECK (char_length(number) <= 16),
    financial_year text NOT NULL,
    note_date      date NOT NULL,
    kind           text NOT NULL CHECK (kind IN ('RETURN', 'PRICE_REDUCTION', 'CORRECTION')),
    reason         text NOT NULL,
    taxable_value  numeric(14,2) NOT NULL,
    cgst           numeric(14,2) NOT NULL,
    sgst           numeric(14,2) NOT NULL,
    round_off      numeric(4,2) NOT NULL DEFAULT 0,
    total          numeric(14,2) NOT NULL,
    shop_copy      jsonb NOT NULL,
    customer_copy  jsonb NOT NULL,
    issued_by      uuid NOT NULL,
    issued_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, number),
    FOREIGN KEY (tenant_id, invoice_id) REFERENCES invoice (tenant_id, id),
    FOREIGN KEY (tenant_id, issued_by) REFERENCES membership (tenant_id, id)
);

CREATE TABLE credit_note_line (
    tenant_id       uuid NOT NULL REFERENCES tenant (id),
    id              uuid NOT NULL DEFAULT uuidv7(),
    credit_note_id  uuid NOT NULL,
    invoice_line_id uuid NOT NULL,
    taxable_value   numeric(14,2) NOT NULL,
    cgst            numeric(14,2) NOT NULL,
    sgst            numeric(14,2) NOT NULL,
    total           numeric(14,2) NOT NULL,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, credit_note_id) REFERENCES credit_note (tenant_id, id),
    FOREIGN KEY (tenant_id, invoice_line_id) REFERENCES invoice_line (tenant_id, id)
);

CREATE TABLE payment (
    tenant_id     uuid NOT NULL REFERENCES tenant (id),
    id            uuid NOT NULL DEFAULT uuidv7(),
    job_id        uuid NOT NULL,
    number        text NOT NULL,
    kind          text NOT NULL CHECK (kind IN ('RECEIPT', 'REFUND', 'REVERSAL')),
    method        text NOT NULL CHECK (method IN ('CASH', 'UPI', 'CARD', 'BANK', 'OLD_GOLD')),
    amount        numeric(14,2) NOT NULL CHECK (amount > 0),
    direction     smallint NOT NULL CHECK (direction IN (-1, 1)),
    reference     text,
    original_id   uuid,
    reason        text,
    business_date date NOT NULL,
    payer_pan     char(10),
    approved_by   uuid,
    by_member     uuid NOT NULL,
    at            timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, original_id) REFERENCES payment (tenant_id, id),
    FOREIGN KEY (tenant_id, approved_by) REFERENCES membership (tenant_id, id),
    FOREIGN KEY (tenant_id, by_member) REFERENCES membership (tenant_id, id)
);
CREATE INDEX payment_by_job ON payment (tenant_id, job_id);

CREATE TABLE old_gold (
    tenant_id        uuid NOT NULL REFERENCES tenant (id),
    payment_id       uuid NOT NULL,
    description      text NOT NULL,
    carat_id         uuid NOT NULL,
    gross_weight     numeric(12,3) NOT NULL CHECK (gross_weight >= 0),
    deduction_weight numeric(12,3) NOT NULL DEFAULT 0 CHECK (deduction_weight >= 0),
    net_weight       numeric(12,3) NOT NULL CHECK (net_weight >= 0),
    loss_percent     numeric(5,2) NOT NULL DEFAULT 0 CHECK (loss_percent BETWEEN 0 AND 100),
    payable_weight   numeric(12,3) NOT NULL CHECK (payable_weight >= 0),
    daily_rate_id    uuid NOT NULL,
    day_rate         numeric(14,2) NOT NULL CHECK (day_rate > 0),
    rate             numeric(14,2) NOT NULL CHECK (rate > 0),
    rate_reason      text,
    rate_changed_by  uuid,
    value            numeric(14,2) NOT NULL,
    PRIMARY KEY (tenant_id, payment_id),
    FOREIGN KEY (tenant_id, payment_id) REFERENCES payment (tenant_id, id),
    FOREIGN KEY (tenant_id, carat_id) REFERENCES carat (tenant_id, id),
    FOREIGN KEY (tenant_id, daily_rate_id) REFERENCES daily_rate (tenant_id, id),
    FOREIGN KEY (tenant_id, rate_changed_by) REFERENCES membership (tenant_id, id)
);

-- ===================== Support =====================

CREATE TABLE attachment (
    tenant_id         uuid NOT NULL REFERENCES tenant (id),
    id                uuid NOT NULL DEFAULT uuidv7(),
    purpose           text NOT NULL CHECK (purpose IN ('DESIGN', 'INTAKE', 'PROGRESS', 'OLD_GOLD', 'HANDOVER', 'SIGNATURE')),
    status            text NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING', 'READY', 'REFUSED')),
    s3_key            text NOT NULL UNIQUE,
    content_type      text NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png')),
    size_bytes        int NOT NULL CHECK (size_bytes > 0),
    job_id            uuid,
    order_item_id     uuid,
    progress_event_id uuid,
    payment_id        uuid,
    uploaded_by       uuid NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
    FOREIGN KEY (tenant_id, order_item_id) REFERENCES order_item (tenant_id, id),
    FOREIGN KEY (tenant_id, progress_event_id) REFERENCES progress_event (tenant_id, id),
    FOREIGN KEY (tenant_id, payment_id) REFERENCES payment (tenant_id, id),
    FOREIGN KEY (tenant_id, uploaded_by) REFERENCES membership (tenant_id, id)
);

CREATE TABLE issued_document (
    tenant_id        uuid NOT NULL REFERENCES tenant (id),
    id               uuid NOT NULL DEFAULT uuidv7(),
    doc_type         text NOT NULL CHECK (doc_type IN ('ESTIMATE', 'ADVANCE_RECEIPT', 'INTAKE_RECEIPT',
                         'OLD_GOLD_RECEIPT', 'INVOICE', 'CREDIT_NOTE', 'REFUND_RECEIPT', 'REPORT')),
    source_id        uuid NOT NULL,
    template_version text NOT NULL,
    content_hash     bytea NOT NULL,
    s3_key           text NOT NULL UNIQUE,
    created_by       uuid NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES membership (tenant_id, id)
);
CREATE INDEX issued_document_lookup ON issued_document (tenant_id, doc_type, source_id, content_hash);

CREATE TABLE audit_log (
    tenant_id  uuid NOT NULL REFERENCES tenant (id),
    id         bigint GENERATED ALWAYS AS IDENTITY,
    at         timestamptz NOT NULL DEFAULT now(),
    by_member  uuid NOT NULL,
    action     text NOT NULL,
    entity     text NOT NULL,
    entity_id  uuid NOT NULL,
    job_id     uuid,
    old_value  jsonb,
    new_value  jsonb,
    reason     text,
    request_id text NOT NULL,
    PRIMARY KEY (tenant_id, id)
);

CREATE TABLE request_key (
    tenant_id   uuid NOT NULL REFERENCES tenant (id),
    member_id   uuid NOT NULL,
    key         uuid NOT NULL,
    route       text NOT NULL,
    body_hash   bytea NOT NULL,
    http_status smallint,
    response    jsonb,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, member_id, key),
    FOREIGN KEY (tenant_id, member_id) REFERENCES membership (tenant_id, id)
);

-- ===================== Shop tenant helper and balance view =====================

CREATE FUNCTION current_tenant() RETURNS uuid
LANGUAGE sql STABLE
AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;

-- LLD 6.2 "Balance due": the only place the balance is worked out.
CREATE VIEW job_balance WITH (security_invoker = true) AS
SELECT j.tenant_id,
       j.id AS job_id,
       COALESCE(inv.total, j.estimate_total) AS bill_total,
       COALESCE(cn.total, 0) AS credit_notes,
       j.retained_amount,
       COALESCE(p.net, 0) AS net_payments,
       COALESCE(inv.total, j.estimate_total) - COALESCE(cn.total, 0) + j.retained_amount - COALESCE(p.net, 0) AS due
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

-- ===================== Shop separation (LLD 3.2) =====================
-- RLS is ENABLED, not FORCED: jewel_owner (migrations, test fixtures) owns the tables and bypasses it;
-- jewel_app owns nothing and cannot bypass it.

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY[
        'membership', 'shop_settings', 'carat', 'category', 'tax_rule', 'daily_rate', 'number_series',
        'customer', 'job', 'price_calculation', 'stone_line', 'order_item', 'estimate_version', 'repair',
        'repair_material', 'sale_item', 'assignment', 'progress_event', 'delivery',
        'invoice', 'invoice_line', 'credit_note', 'credit_note_line', 'payment', 'old_gold',
        'attachment', 'issued_document', 'audit_log', 'request_key']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY shop_only ON %I USING (tenant_id = current_tenant()) '
                       'WITH CHECK (tenant_id = current_tenant())', t);
    END LOOP;
END $$;

-- The person choosing a shop at sign-in can read their own memberships.
CREATE POLICY own_memberships ON membership FOR SELECT
    USING (app_user_id = nullif(current_setting('app.user_id', true), '')::uuid);

-- ===================== What the server's account may do (LLD 3.3) =====================
-- No default privileges: a table added later is closed until its migration grants it, and GrantsTest
-- compares the real grants with expected-grants.csv.

REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO jewel_app;
GRANT EXECUTE ON FUNCTION current_tenant() TO jewel_app;

-- Add only
GRANT SELECT, INSERT ON subscription, platform_audit, tax_rule, daily_rate, price_calculation, stone_line,
    estimate_version, repair_material, progress_event, delivery, invoice_line, credit_note, credit_note_line,
    payment, old_gold, issued_document, audit_log TO jewel_app;

-- Add, and change only status and cancellation columns
GRANT SELECT, INSERT ON invoice TO jewel_app;
GRANT UPDATE (status, cancelled_at, cancelled_by, cancel_reason) ON invoice TO jewel_app;

-- Add and change
GRANT SELECT, INSERT, UPDATE ON plan, tenant, app_user, device, membership, shop_settings, carat, category,
    number_series, customer, job, order_item, repair, sale_item, assignment TO jewel_app;

-- Add and change, and delete for the cleaning tasks
GRANT SELECT, INSERT, UPDATE, DELETE ON session, otp_request, sign_in_log, attachment, request_key TO jewel_app;

GRANT SELECT ON job_balance TO jewel_app;

-- ===================== Database rules (HLD 6.2, LLD 3, 7) =====================

-- One active bill for each job. A replacement is possible only after the first is cancelled or credited.
CREATE UNIQUE INDEX one_active_invoice ON invoice (tenant_id, job_id) WHERE status = 'ISSUED';

-- Frozen bills: after issue only the status and cancellation columns may change.
CREATE FUNCTION invoice_frozen() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF (to_jsonb(NEW) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'cancelled_at', 'cancelled_by', 'cancel_reason']) THEN
        RAISE EXCEPTION 'issued invoice % is frozen', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER invoice_frozen BEFORE UPDATE ON invoice FOR EACH ROW EXECUTE FUNCTION invoice_frozen();

-- A final weight that differs from the intake weight needs a reason (FR-REP-08).
ALTER TABLE repair ADD CONSTRAINT repair_weight_reason
    CHECK (final_weight IS NULL OR final_weight = intake_weight OR weight_reason IS NOT NULL);

-- Numbers are unique within a shop.
CREATE UNIQUE INDEX job_number_unique ON job (tenant_id, number) WHERE number IS NOT NULL;
ALTER TABLE payment ADD CONSTRAINT payment_number_unique UNIQUE (tenant_id, number);
