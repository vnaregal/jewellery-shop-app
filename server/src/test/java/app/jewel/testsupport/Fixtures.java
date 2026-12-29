package app.jewel.testsupport;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Inserts minimal valid rows as jewel_owner (bypasses RLS). */
public final class Fixtures {

    private final JdbcClient o = JdbcClient.create(TestDb.get().owner());
    private final Map<UUID, UUID> ownerOf = new HashMap<>();
    private int seq;

    private int next() {
        return ++seq;
    }

    public UUID tenant() {
        UUID id = UUID.randomUUID();
        o.sql("insert into tenant (id, name) values (:id, :n)").param("id", id).param("n", "Shop " + id).update();
        ownerOf.put(id, member(id, "OWNER"));
        return id;
    }

    /** A shop as the platform administrator makes it, but with one ornament type. State 29, without a GST number. */
    public UUID shop() {
        UUID t = tenant();
        o.sql("""
                insert into shop_settings (tenant_id, legal_name, address, state_code, phone, bill_prefix)
                values (:t, 'Shop', 'Market Road', '29', '0836 000000', 'INV')
                """).param("t", t).update();
        o.sql("""
                insert into carat (tenant_id, code, fineness, sort_order)
                values (:t, '24K', 999.0, 1), (:t, '22K', 916.0, 2), (:t, '18K', 750.0, 3)
                """).param("t", t).update();
        o.sql("insert into category (tenant_id, name_en, hsn) values (:t, 'Chain', '7113')").param("t", t).update();
        return t;
    }

    public UUID member(UUID tenant, String role) {
        return memberFor(tenant, user(), role);
    }

    /** A person with a random Indian mobile number. */
    public UUID user() {
        return user("+919" + String.format("%09d", java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000_000)));
    }

    public UUID user(String mobile) {
        UUID user = UUID.randomUUID();
        o.sql("insert into app_user (id, mobile) values (:id, :m)").param("id", user).param("m", mobile).update();
        return user;
    }

    public UUID memberFor(UUID tenant, UUID user, String role) {
        UUID id = UUID.randomUUID();
        o.sql("insert into membership (tenant_id, id, app_user_id, name, role) values (:t, :id, :u, :n, :r)")
                .param("t", tenant).param("id", id).param("u", user).param("n", role + next()).param("r", role).update();
        return id;
    }

    public UUID owner(UUID tenant) {
        return ownerOf.get(tenant);
    }

    public UUID customer(UUID tenant) {
        UUID id = UUID.randomUUID();
        o.sql("insert into customer (tenant_id, id, name, created_by) values (:t, :id, :n, :by)")
                .param("t", tenant).param("id", id).param("n", "Customer " + next()).param("by", owner(tenant)).update();
        return id;
    }

    public UUID job(UUID tenant, UUID customer, String type) {
        String status = switch (type) {
            case "ORDER" -> "BOOKED";
            case "REPAIR" -> "RECEIVED";
            default -> "OPEN";
        };
        UUID id = UUID.randomUUID();
        o.sql("""
                insert into job (tenant_id, id, type, customer_id, status, business_date, created_by)
                values (:t, :id, :ty, :c, :s, current_date, :by)
                """).param("t", tenant).param("id", id).param("ty", type).param("c", customer).param("s", status)
                .param("by", owner(tenant)).update();
        return id;
    }

    public UUID invoice(UUID tenant, UUID job, String number, BigDecimal total) {
        UUID id = UUID.randomUUID();
        o.sql("""
                insert into invoice (tenant_id, id, job_id, number, financial_year, invoice_date, due_date, title,
                    shop_copy, customer_copy, place_of_supply, taxable_value, cgst, sgst, round_off, total, issued_by)
                values (:t, :id, :j, :n, '26-27', current_date, current_date, 'TAX_INVOICE',
                    '{}'::jsonb, '{}'::jsonb, '29', :tot, 0, 0, 0, :tot, :by)
                """).param("t", tenant).param("id", id).param("j", job).param("n", number).param("tot", total)
                .param("by", owner(tenant)).update();
        return id;
    }

    public UUID creditNote(UUID tenant, UUID invoice, BigDecimal total) {
        UUID id = UUID.randomUUID();
        o.sql("""
                insert into credit_note (tenant_id, id, invoice_id, number, financial_year, note_date, kind, reason,
                    taxable_value, cgst, sgst, total, shop_copy, customer_copy, issued_by)
                values (:t, :id, :i, :n, '26-27', current_date, 'RETURN', 'test', :tot, 0, 0, :tot,
                    '{}'::jsonb, '{}'::jsonb, :by)
                """).param("t", tenant).param("id", id).param("i", invoice).param("n", "C" + next()).param("tot", total)
                .param("by", owner(tenant)).update();
        return id;
    }

    public UUID payment(UUID tenant, UUID job, String kind, BigDecimal amount) {
        return payment(tenant, job, kind, "CASH", amount);
    }

    public UUID payment(UUID tenant, UUID job, String kind, String method, BigDecimal amount) {
        UUID id = UUID.randomUUID();
        o.sql("""
                insert into payment (tenant_id, id, job_id, number, kind, method, amount, direction, business_date, by_member)
                values (:t, :id, :j, :n, :k, :m, :a, :d, current_date, :by)
                """).param("t", tenant).param("id", id).param("j", job).param("n", "RCP/" + next())
                .param("k", kind).param("m", method).param("a", amount).param("d", kind.equals("RECEIPT") ? 1 : -1)
                .param("by", owner(tenant)).update();
        return id;
    }

    public UUID refund(UUID tenant, UUID job, UUID original, BigDecimal amount) {
        return correction(tenant, job, "REFUND", original, "CASH", amount);
    }

    /** A REFUND or REVERSAL of a receipt. */
    public UUID correction(UUID tenant, UUID job, String kind, UUID original, String method, BigDecimal amount) {
        UUID id = UUID.randomUUID();
        o.sql("""
                insert into payment (tenant_id, id, job_id, number, kind, method, amount, direction, original_id, reason,
                    approved_by, business_date, by_member)
                values (:t, :id, :j, :n, :k, :m, :a, -1, :o, 'Test', :by, current_date, :by)
                """).param("t", tenant).param("id", id).param("j", job).param("n", "RFD/" + next()).param("k", kind)
                .param("m", method).param("a", amount).param("o", original).param("by", owner(tenant)).update();
        return id;
    }

    /** One valid row in every one of the 29 shop tables, for the given shop. */
    public void seedAll(UUID t) {
        UUID by = owner(t);
        UUID cust = customer(t);
        UUID orderJob = job(t, cust, "ORDER");
        UUID repairJob = job(t, cust, "REPAIR");
        UUID saleJob = job(t, cust, "SALE");
        UUID carat = UUID.randomUUID();
        UUID cat = UUID.randomUUID();
        UUID rate = UUID.randomUUID();
        UUID calc = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        UUID inv = invoice(t, orderJob, "INV" + next(), new BigDecimal("100.00"));
        UUID line = UUID.randomUUID();
        UUID cn = creditNote(t, inv, new BigDecimal("10.00"));
        UUID pay = payment(t, orderJob, "RECEIPT", new BigDecimal("50.00"));
        UUID event = UUID.randomUUID();
        var p = (java.util.function.BiConsumer<String, Object[]>) (sql, kv) -> {
            var s = o.sql(sql);
            for (int i = 0; i < kv.length; i += 2) {
                s = s.param((String) kv[i], kv[i + 1]);
            }
            s.update();
        };
        p.accept("insert into shop_settings (tenant_id, legal_name, address, state_code, phone, bill_prefix) "
                + "values (:t, 'Shop', 'Addr', '29', '080', 'SLJ')", new Object[] {"t", t});
        p.accept("insert into carat (tenant_id, id, code, fineness) values (:t, :id, '22K', 916.0)",
                new Object[] {"t", t, "id", carat});
        p.accept("insert into category (tenant_id, id, name_en) values (:t, :id, 'Chain')",
                new Object[] {"t", t, "id", cat});
        p.accept("insert into tax_rule (tenant_id, work_type, component, gst_rate, effective_from) "
                + "values (:t, 'JEWELLERY', 'METAL', 3, current_date)", new Object[] {"t", t});
        p.accept("insert into daily_rate (tenant_id, id, carat_id, business_date, rate, entered_by) "
                + "values (:t, :id, :c, current_date, 10000, :by)", new Object[] {"t", t, "id", rate, "c", carat, "by", by});
        p.accept("insert into number_series (tenant_id, doc_type, period, last_no) values (:t, 'INVOICE', '26-27', 1)",
                new Object[] {"t", t});
        p.accept("insert into price_calculation (tenant_id, id, job_id, purpose, engine_version, subtotal, total, created_by) "
                + "values (:t, :id, :j, 'ESTIMATE', 1, 100, 100, :by)", new Object[] {"t", t, "id", calc, "j", orderJob, "by", by});
        p.accept("insert into stone_line (tenant_id, calculation_id, line_no, name, value) values (:t, :c, 1, 'Ruby', 10)",
                new Object[] {"t", t, "c", calc});
        p.accept("insert into order_item (tenant_id, id, job_id, line_no, category_id, carat_id, description) "
                + "values (:t, :id, :j, 1, :cat, :car, 'Chain')", new Object[] {"t", t, "id", item, "j", orderJob, "cat", cat, "car", carat});
        p.accept("insert into estimate_version (tenant_id, order_item_id, version_no, calculation_id, created_by) "
                + "values (:t, :i, 1, :c, :by)", new Object[] {"t", t, "i", item, "c", calc, "by", by});
        p.accept("insert into repair (tenant_id, job_id, category_id, carat_id, problem, intake_weight) "
                + "values (:t, :j, :cat, :car, 'Broken clasp', 5.000)", new Object[] {"t", t, "j", repairJob, "cat", cat, "car", carat});
        p.accept("insert into repair_material (tenant_id, job_id, kind, direction, reason, recorded_by) "
                + "values (:t, :j, 'GOLD', 'ADDED', 'fix', :by)", new Object[] {"t", t, "j", repairJob, "by", by});
        p.accept("insert into sale_item (tenant_id, job_id, line_no, category_id, carat_id, description, rate, rate_id, calculation_id) "
                + "values (:t, :j, 1, :cat, :car, 'Ring', 10000, :r, :c)", new Object[] {"t", t, "j", saleJob, "cat", cat, "car", carat, "r", rate, "c", calc});
        p.accept("insert into assignment (tenant_id, job_id, order_item_id, goldsmith_id, assigned_by) "
                + "values (:t, :j, :i, :by, :by)", new Object[] {"t", t, "j", orderJob, "i", item, "by", by});
        p.accept("insert into progress_event (tenant_id, id, job_id, new_status, by_member) values (:t, :id, :j, 'BOOKED', :by)",
                new Object[] {"t", t, "id", event, "j", orderJob, "by", by});
        p.accept("insert into delivery (tenant_id, job_id, kind, recipient, by_member) values (:t, :j, 'DELIVERED', 'Self', :by)",
                new Object[] {"t", t, "j", saleJob, "by", by});
        p.accept("insert into invoice_line (tenant_id, id, invoice_id, line_no, calculation_id, description, details, gst_rate, "
                + "taxable_value, cgst, sgst, total) values (:t, :id, :i, 1, :c, 'Chain', '{}'::jsonb, 3, 100, 0, 0, 100)",
                new Object[] {"t", t, "id", line, "i", inv, "c", calc});
        p.accept("insert into credit_note_line (tenant_id, credit_note_id, invoice_line_id, taxable_value, cgst, sgst, total) "
                + "values (:t, :cn, :l, 10, 0, 0, 10)", new Object[] {"t", t, "cn", cn, "l", line});
        p.accept("insert into old_gold (tenant_id, payment_id, description, carat_id, gross_weight, net_weight, payable_weight, "
                + "daily_rate_id, day_rate, rate, value) values (:t, :p, 'Bangle', :car, 5, 5, 5, :r, 10000, 10000, 50000)",
                new Object[] {"t", t, "p", pay, "car", carat, "r", rate});
        p.accept("insert into attachment (tenant_id, purpose, s3_key, content_type, size_bytes, job_id, uploaded_by) "
                + "values (:t, 'DESIGN', :k, 'image/jpeg', 1000, :j, :by)", new Object[] {"t", t, "k", "k/" + UUID.randomUUID(), "j", orderJob, "by", by});
        p.accept("insert into issued_document (tenant_id, doc_type, source_id, template_version, content_hash, s3_key, created_by) "
                + "values (:t, 'INVOICE', :s, 'v1', '\\x01'::bytea, :k, :by)", new Object[] {"t", t, "s", inv, "k", "d/" + UUID.randomUUID(), "by", by});
        p.accept("insert into audit_log (tenant_id, by_member, action, entity, entity_id, request_id) "
                + "values (:t, :by, 'TEST', 'job', :e, 'req-1')", new Object[] {"t", t, "by", by, "e", orderJob});
        p.accept("insert into request_key (tenant_id, member_id, key, route, body_hash) values (:t, :by, :k, '/x', '\\x01'::bytea)",
                new Object[] {"t", t, "by", by, "k", UUID.randomUUID()});
    }
}
