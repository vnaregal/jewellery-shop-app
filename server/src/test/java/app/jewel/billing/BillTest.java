package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BillTest extends BillingTest {

    private static BigDecimal sum(JsonNode bill, String column) {
        return each(bill.path("lines"), column).stream().map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private JsonNode again(JsonNode bill) {
        Response r = call("GET", INVOICES + "/" + text(bill, "id"), shop.owner(), null);
        done(r, 200);
        return r.json();
    }

    /** SRS 5.2 (AC-05, AC-08, AC-16, and the words of AC-19). */
    @Test
    void srsFinalBill() {
        settings("bill_prefix = 'SLJ', due_days = 7");
        JsonNode o = booked();
        paid(o, "CASH", "20000");
        done(gold(o, staff.token()), 201);
        nextMorning();
        rate("22K", "10300");
        finish(o);
        JsonNode b = billed(o, "123534.00");
        assertThat(text(b, "number")).isEqualTo("SLJ/" + Numbering.financialYear(today()) + "/0001");
        assertThat(text(b, "title")).isEqualTo("TAX_INVOICE");
        assertThat(text(b, "status")).isEqualTo("ISSUED");
        assertThat(text(b, "invoiceDate")).isEqualTo(today().toString());
        assertThat(text(b, "dueDate")).isEqualTo(today().plusDays(7).toString());
        assertThat(text(b, "taxableValue")).isEqualTo("119936.00");
        assertThat(text(b, "cgst")).isEqualTo("1799.04");
        assertThat(text(b, "sgst")).isEqualTo("1799.04");
        assertThat(text(b, "roundOff")).isEqualTo("-0.08");
        assertThat(text(b, "total")).isEqualTo("123534.00");
        assertThat(text(b, "totalInWords")).isEqualTo("One lakh twenty three thousand five hundred thirty four only");
        assertThat(b.path("balance").path("estimated").asBoolean(true)).isFalse();
        assertThat(text(b, "balance", "netPayments")).isEqualTo("68000.00");
        assertThat(text(b, "balance", "due")).isEqualTo("55534.00");
        assertThat(b.path("payments")).hasSize(2);
        assertThat(text(b, "placeOfSupply")).isEqualTo("29");
        assertThat(b.path("reverseCharge").asBoolean(true)).isFalse();
        assertThat(b.path("replacesId").isNull()).isTrue();

        JsonNode line = b.path("lines").path(0);
        assertThat(b.path("lines")).hasSize(1);
        assertThat(text(line, "name")).isEqualTo("Chain");
        assertThat(text(line, "description")).isEqualTo("Rope chain");
        assertThat(text(line, "hsn")).isEqualTo("7113");
        assertThat(text(line, "carat")).isEqualTo("22K");
        assertThat(text(line, "fineness")).isEqualTo("916.0");
        assertThat(text(line, "gstRate")).isEqualTo("3.00");
        assertThat(text(line, "price", "rate")).isEqualTo("10000.00");
        assertThat(text(line, "price", "grossWeight")).isEqualTo("10.900");
        assertThat(text(line, "price", "netWeight")).isEqualTo("10.400");
        assertThat(text(line, "total")).isEqualTo("123534.08");
        assertThat(again(b)).isEqualTo(b);
        assertThat(audit(shop.id()).getLast().action()).isEqualTo("BILL_ISSUED");
    }

    /** AC-17, AC-18 */
    @Test
    void gstNumbers() {
        db.sql("update customer set gstin = '29AAGCB7383J1Z4', delivery_address = 'Fort Road' where id = :c").param("c", customer).update();
        JsonNode b = billed(finished(), "123534.00");
        assertThat(text(b, "customer", "gstin")).isEqualTo("29AAGCB7383J1Z4");
        assertThat(text(b, "customer", "address")).isEqualTo("1 Temple Street");
        assertThat(text(b, "customer", "deliveryAddress")).isEqualTo("Fort Road");
        assertThat(text(b, "shop", "gstin")).isEqualTo("29ABCDE1234F1ZW");

        settings("gstin = null, legal_name = 'New name', address = 'New road', bill_prefix = 'NEW', bill_terms = '{No returns}'");
        db.sql("update customer set name = 'New name' where id = :c").param("c", customer).update();
        db.sql("update category set name_en = 'Other', hsn = null where tenant_id = :t").param("t", shop.id()).update();
        assertThat(again(b)).isEqualTo(b);

        JsonNode plain = billed(finished(), "119936.00");
        assertThat(text(plain, "title")).isEqualTo("INVOICE");
        assertThat(text(plain, "number")).startsWith("NEW/").endsWith("/0002");
        assertThat(plain.path("shop").path("gstin").isNull()).isTrue();
        assertThat(each(plain.path("shop").path("billTerms"))).containsExactly("No returns");
        assertThat(plain.path("customer").path("gstin").isNull()).isTrue();
        assertThat(plain.path("lines").path(0).path("hsn").isNull()).isTrue();
        assertThat(text(plain, "cgst")).isEqualTo("0.00");
        assertThat(text(plain, "lines", "0", "gstRate")).isEqualTo("0.00");
    }

    @Test
    void severalRates() {
        int rate = 1;
        for (String part : List.of("METAL", "MAKING", "STONE", "HALLMARK", "OTHER")) {
            db.sql("update tax_rule set gst_rate = :r where tenant_id = :t and component = :c").param("r", rate++)
                    .param("t", shop.id()).param("c", part).update();
        }
        @SuppressWarnings("unchecked")
        Map<String, Object>[] items = new Map[30];
        for (int i = 0; i < 30; i++) {
            items[i] = item("hallmarkCharge", "45.50", "otherCharge", "99.99", "discountType", "AMOUNT", "discountValue", "10.01",
                    "reason", "Asked for it");
        }
        settings("staff_discount_limit = 100000, staff_can_change_charges = true, pan_limit = 90000000");
        JsonNode o = book(draft(items));
        for (int i = 0; i < 30; i++) {
            ready(o, i);
        }
        JsonNode b = billed(o, text(read(o), "balance", "billTotal"));
        assertThat(b.path("lines")).hasSize(150);
        assertThat(each(b.path("lines"), "lineNo")).last().isEqualTo("150");
        assertThat(each(b.path("lines"), "gstRate").subList(0, 6)).containsExactly("1.00", "2.00", "3.00", "4.00", "5.00", "1.00");
        assertThat(each(b.path("lines"), "discount").subList(0, 6)).containsExactly("10.01", "0.00", "0.00", "0.00", "0.00", "10.01");
        assertThat(sum(b, "taxableValue")).isEqualTo(text(b, "taxableValue"));
        assertThat(sum(b, "cgst")).isEqualTo(text(b, "cgst"));
        assertThat(sum(b, "total").add(new BigDecimal(text(b, "roundOff")))).isEqualTo(text(b, "total"));
    }

    @Test
    void refusedBills() {
        refused(bill(booked(), "118862.00"), 409, "NOT_READY");
        refused(bill(draft(item()), "118862.00"), 409, "NOT_READY");
        JsonNode o = finished();
        refused(bill(o, null), 400, "FIELD_INVALID");
        refused(bill(o, "123534.00", "customerPan", "ABC"), 400, "FIELD_INVALID");
        db.sql("update category set hsn = null where tenant_id = :t").param("t", shop.id()).update();
        Response hsn = bill(o, "123534.00");
        refused(hsn, 409, "HSN_MISSING");
        assertThat(each(hsn.json().path("params").path("categories"))).containsExactly("Chain");
        db.sql("update category set hsn = '7113' where tenant_id = :t").param("t", shop.id()).update();

        db.sql("update customer set address = null where id = :c").param("c", customer).update();
        Response address = bill(o, "123534.00");
        refused(address, 422, "ADDRESS_NEEDED");
        assertThat(address.json().path("params").path("canAcknowledge").asBoolean()).isTrue();
        assertThat(count("invoice")).isZero();
        done(bill(o, "123534.00", "acknowledge", List.of("ADDRESS_NEEDED")), 201);
        refused(bill(o, "123534.00"), 409, "BILL_ACTIVE");
        assertThat(count("invoice")).isOne();
    }

    @Test
    void panOnABigBill() {
        JsonNode o = book(draft(item("grossWeight", "50")));
        ready(o, 0);
        String total = text(o, "balance", "billTotal");
        refused(bill(o, total), 422, "PAN_NEEDED");
        Response r = bill(o, total, "customerPan", PAN);
        done(r, 201);
        assertThat(r.body() + call("GET", INVOICES + "/" + text(r.json(), "id"), shop.owner(), null).body()).doesNotContain(PAN);
        assertThat(db.sql("select customer_copy->>'pan' from invoice where tenant_id = :t").param("t", shop.id())
                .query(String.class).single()).isEqualTo(PAN);
        assertThat(audit(shop.id())).noneMatch(a -> a.toString().contains(PAN));

        JsonNode second = book(draft(item("grossWeight", "50")));
        ready(second, 0);
        done(bill(second, total, "acknowledge", List.of("PAN_NEEDED")), 201);
    }

    /** The GST rates are those of the day of the bill. */
    @Test
    void gstChanged() {
        JsonNode o = finished();
        gst("METAL", "5", today());
        Response r = bill(o, "123534.00");
        refused(r, 409, "TOTAL_CHANGED");
        assertThat(text(r.json(), "params", "total")).isEqualTo("125780.00");
        assertThat(r.json().path("params").path("items")).hasSize(1);
        assertThat(read(o)).isEqualTo(o);
        JsonNode b = billed(o, "125780.00");
        assertThat(b.path("lines")).hasSize(2);
        assertThat(text(read(o), "items", "0", "finalPrice", "total")).isEqualTo("125780.48");
        assertThat(text(read(o), "balance", "billTotal")).isEqualTo("125780.00");
    }

    @Test
    void registrationChanged() {
        JsonNode o = finished();
        settings("gstin = null");
        refused(bill(o, "123534.00"), 409, "TOTAL_CHANGED");
        settings("gstin = '29ABCDE1234F1ZW'");
        assertThat(text(billed(o, "123534.00"), "title")).isEqualTo("TAX_INVOICE");
        JsonNode second = finished();
        settings("gstin = null");
        assertThat(text(billed(second, "119936.00"), "title")).isEqualTo("INVOICE");
    }

    /** The GST number is removed while the bill is being made. Title, number and tax still belong together. */
    @Test
    void registrationChangedMeanwhile() throws Exception {
        settings("gstin = null");
        JsonNode o = finished();
        settings("gstin = '29ABCDE1234F1ZW'"); // so the bill gets a new price, and must write the item
        try (var c = app.jewel.testsupport.TestDb.get().owner().getConnection();
                var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            c.setAutoCommit(false);
            java.util.concurrent.Future<Response> bill;
            try (var s = c.createStatement()) {
                s.execute("select 1 from order_item where job_id = '" + text(o, "id") + "' for update");
                bill = pool.submit(() -> bill(o, "123534.00"));
                until(() -> waiting() == 1);
                var removed = pool.submit(() -> settings("gstin = null"));
                until(() -> removed.isDone() || waiting() == 2);
            } finally {
                c.rollback();
                c.setAutoCommit(true);
            }
            Response r = bill.get(30, java.util.concurrent.TimeUnit.SECONDS);
            done(r, 201);
            assertThat(text(r.json(), "title")).isEqualTo("TAX_INVOICE");
            assertThat(text(r.json(), "shop", "gstin")).isEqualTo("29ABCDE1234F1ZW");
            assertThat(text(r.json(), "cgst")).isEqualTo("1799.04");
        }
    }

    private static void until(java.util.function.BooleanSupplier ready) throws InterruptedException {
        for (int i = 0; i < 500 && !ready.getAsBoolean(); i++) {
            Thread.sleep(10);
        }
        assertThat(ready.getAsBoolean()).isTrue();
    }

    /** Everything taken off: the bill is still a bill. */
    @Test
    void nothingToPay() {
        settings("staff_discount_limit = 1000000");
        JsonNode o = book(draft(item("discountType", "PERCENT", "discountValue", "100")));
        ready(o, 0);
        assertThat(text(billed(o, "0.00"), "totalInWords")).isEqualTo("Zero only");
    }

    @Test
    void paymentsAfterTheBill() {
        JsonNode o = finished();
        UUID key = UUID.randomUUID();
        var advance = fields("jobId", text(o, "id"), "method", "UPI", "amount", "123534");
        Response first = save(PAYMENTS, staff.token(), key, advance);
        done(first, 201);
        billed(o, "123534.00");
        assertThat(save(PAYMENTS, staff.token(), key, advance).json()).isEqualTo(first.json()); // the answer had been lost
        Response more = pay(o, "UPI", "0.01", "acknowledge", List.of("MORE_THAN_DUE"));
        refused(more, 422, "MORE_THAN_DUE");
        assertThat(more.json().path("params").path("canAcknowledge").asBoolean(true)).isFalse();
        done(gold(o, staff.token()), 201);
        assertThat(due(o)).isEqualTo("-48000.00");
    }

    @Test
    void list() {
        JsonNode first = billed(finished(), "123534.00");
        LocalDate day = today();
        nextMorning();
        rate("22K", "10000");
        JsonNode second = billed(finished(), "123534.00");
        assertThat(listed("")).containsExactly(text(second, "number"), text(first, "number"));
        assertThat(listed("to=" + day)).containsExactly(text(first, "number"));
        assertThat(listed("from=" + today() + "&status=ISSUED")).containsExactly(text(second, "number"));
        assertThat(listed("status=CANCELLED")).isEmpty();
        assertThat(listed("jobId=" + text(first, "jobId"))).containsExactly(text(first, "number"));
        refused(call("GET", INVOICES + "?status=PAID", staff.token(), null), 400, "FIELD_INVALID");
        List<String> seen = new ArrayList<>();
        JsonNode page = call("GET", INVOICES + "?limit=1", staff.token(), null).json();
        seen.addAll(each(page.path("items"), "number"));
        seen.addAll(listed("limit=1&cursor=" + text(page, "nextCursor")));
        assertThat(seen).containsExactly(text(second, "number"), text(first, "number"));
    }

    private List<String> listed(String query) {
        Response r = call("GET", INVOICES + "?" + query, staff.token(), null);
        done(r, 200);
        return each(r.json().path("items"), "number");
    }
}
