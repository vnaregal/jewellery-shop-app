package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The shop no longer needs a person's details (FR-CUS-04). */
class HideTest extends DirectoryTest {

    private static final String MOBILE = "9812345670";
    private static final String GSTIN = "27AAPFU0939F1ZV";

    /** Finished and billed at 123534.00, with this much paid, and handed over by the owner. */
    private JsonNode handedOver(JsonNode customer, String paid) {
        JsonNode order = finish(book(orderFor(customer)));
        paid(order, "UPI", paid, "acknowledge", List.of("MORE_THAN_DUE"));
        billed(order, "123534.00", "acknowledge", List.of("ADDRESS_NEEDED"));
        done(deliver(order, shop.owner(), "approvedCredit", "1.00"), 200);
        return order;
    }

    private void stoppedBy(JsonNode customer, JsonNode order) {
        Response r = hide(person(customer));
        refused(r, 409, "JOBS_OPEN");
        JsonNode jobs = r.json().path("params").path("jobs");
        assertThat(each(jobs, "id")).containsExactly(text(order, "id"));
        assertThat(text(jobs, "0", "number")).isEqualTo(text(read(order), "number"));
        assertThat(person(customer).path("hidden").asBoolean(true)).isFalse();
    }

    @Test
    void openWork() {
        JsonNode customer = customer("Asha", null);
        JsonNode order = orderFor(customer);
        stoppedBy(customer, order);
        book(order);
        stoppedBy(customer, order);
        finish(read(order));
        stoppedBy(customer, order);
        done(saveNew(path(order) + "/cancel", shop.owner(), body(read(order).path("version").asInt(), "reason", "Not wanted")), 200);
        done(hide(person(customer)), 200);
    }

    @Test
    void moneyOwed() {
        for (String paid : List.of("123533.00", "123535.00")) {
            JsonNode customer = customer("Asha", null);
            stoppedBy(customer, handedOver(customer, paid));
        }
        for (String paid : List.of("123533.01", "123534.99")) {
            JsonNode customer = customer("Asha", null);
            handedOver(customer, paid);
            done(hide(customer), 200);
        }
    }

    /** The next bill needs the customer's details. */
    @Test
    void billMissing() {
        JsonNode customer = customer("Asha", null);
        JsonNode order = handedOver(customer, "123534.00");
        done(cancelBill(UUID.fromString(text(read(order), "bill", "id"))), 200);
        stoppedBy(customer, order);
    }

    @Test
    void namesTheOldestTen() {
        JsonNode customer = customer("Asha", null);
        List<String> orders = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            orders.add(text(orderFor(customer), "id"));
        }
        Response r = hide(customer);
        refused(r, 409, "JOBS_OPEN");
        assertThat(each(r.json().path("params").path("jobs"), "id")).isEqualTo(orders.subList(0, 10));
    }

    /** Every text of every table is searched, so a new table with a copy of a name is found here. */
    @Test
    void everywhere() {
        settings("pan_limit = 1000");
        JsonNode customer = customer("Zebuname", MOBILE, "address", "Zebustreet", "deliveryAddress", "Zebudelivery", "stateCode", "27",
                "email", "zebu@example.com", "pan", PAN, "gstin", GSTIN, "messageConsent", true);
        JsonNode duplicate = customer("Zebuother", MOBILE, "address", "Zebuelsewhere", "deliveryAddress", "Zebuthere", "stateCode", "29",
                "email", "zebuother@example.com", "pan", PAN, "gstin", GSTIN, "messageConsent", true);
        merged(customer, duplicate);
        JsonNode order = finish(book(orderFor(customer)));
        billed(order, "123534.00", "customerPan", PAN);
        paid(order, "CASH", "100000", "payerPan", PAN);
        paid(order, "UPI", "23534");
        done(deliver(order, staff.token(), "recipient", "Zebuname"), 200);
        assertThat(placesOf()).contains("customer.name", "customer.mobile", "customer.address", "customer.delivery_address",
                "customer.email", "customer.pan", "customer.gstin");

        Response r = hide(person(customer));
        done(r, 200);
        assertThat(placesOf()).containsExactlyInAnyOrder("invoice.customer_copy", "invoice.customer_gstin", "payment.payer_pan",
                "delivery.recipient", "request_key.response");
        for (JsonNode record : List.of(customer, duplicate)) {
            JsonNode now = person(record);
            assertThat(text(now, "name")).isEqualTo("Hidden customer");
            assertThat(now.path("hidden").asBoolean(false)).isTrue();
            assertThat(now.path("messageConsent").asBoolean(true)).isFalse();
            for (String detail : List.of("mobile", "address", "deliveryAddress", "stateCode", "email", "pan", "gstin", "messageConsentAt")) {
                assertThat(now.has(detail)).isTrue();
                assertThat(text(now, detail)).as(detail).isNull();
            }
        }
        assertThat(r.json()).isEqualTo(person(customer));
        assertThat(audit(shop.id())).filteredOn(a -> a.action().equals("CUSTOMER_HIDDEN")).singleElement().satisfies(a -> {
            assertThat(a.entity()).isEqualTo("customer");
            assertThat(a.entityId()).hasToString(text(customer, "id"));
            assertThat(a.reason()).isEqualTo("Asked for it");
            assertThat(a.before()).isEmpty();
            assertThat(a.after().toString()).isEqualTo("{\"mergedRecords\":1}");
        });
    }

    /** The columns of this shop that hold any of the details. */
    private Set<String> placesOf() {
        Set<String> found = new TreeSet<>();
        List<Map<String, Object>> columns = db.sql("""
                select c.table_name as t, c.column_name as c from information_schema.columns c
                join information_schema.tables b on b.table_schema = c.table_schema and b.table_name = c.table_name
                where c.table_schema = 'public' and b.table_type = 'BASE TABLE'
                  and c.data_type in ('text', 'jsonb', 'json', 'character', 'character varying', 'ARRAY')
                  and exists (select 1 from information_schema.columns x where x.table_schema = 'public'
                              and x.table_name = c.table_name and x.column_name = 'tenant_id')
                """).query().listOfRows();
        assertThat(columns).hasSizeGreaterThan(60);
        for (Map<String, Object> c : columns) {
            int n = db.sql("select count(*) from " + c.get("t") + " where tenant_id = :t and " + c.get("c") + "::text ~* :any")
                    .param("t", shop.id()).param("any", "zebu|" + MOBILE + "|" + PAN + "|" + GSTIN).query(Integer.class).single();
            if (n > 0) {
                found.add(c.get("t") + "." + c.get("c"));
            }
        }
        return found;
    }

    @Test
    void afterwards() {
        JsonNode customer = customer("Asha", MOBILE, "address", "Gokul Road");
        JsonNode order = handedOver(customer, "123534.00");
        String bill = text(read(order), "bill", "id");
        JsonNode billBefore = printed(bill);
        JsonNode payment = call("GET", PAYMENTS + "?jobId=" + text(order, "id"), staff.token(), null).json().path("items").path(0);
        done(hide(customer), 200);

        assertThat(call("GET", CUSTOMERS, staff.token(), null).json().path("items").toString()).doesNotContain(text(customer, "id"));
        assertThat(text(read(order), "customerName")).isEqualTo("Hidden customer");
        assertThat(each(call("GET", ORDERS, staff.token(), null).json().path("items"), "customerName")).containsOnly("Hidden customer");
        assertThat(each(call("GET", PAYMENTS, staff.token(), null).json().path("items"), "customerName")).containsOnly("Hidden customer");
        assertThat(printed(bill)).isEqualTo(billBefore);
        assertThat(text(billBefore, "customer", "name")).isEqualTo("Asha");

        JsonNode now = person(customer);
        refused(call("PATCH", CUSTOMERS + "/" + text(customer, "id"), staff.token(), body(now.path("version").asInt(), "name", "Asha")),
                409, "CUSTOMER_CLOSED");
        refused(hide(now), 409, "CUSTOMER_CLOSED");
        refused(saveNew(ORDERS, staff.token(), fields("customerId", text(customer, "id"), "items", List.of(item()))), 400, "FIELD_INVALID");
        refused(cancelBill(UUID.fromString(bill)), 409, "CUSTOMER_HIDDEN");
        assertThat(text(call("GET", INVOICES + "/" + bill, staff.token(), null).json(), "status")).isEqualTo("ISSUED");
        done(saveNew(PAYMENTS + "/" + text(payment, "id") + "/reverse", shop.owner(), fields("reason", "Bounced")), 201);

        JsonNode again = customer("Asha", MOBILE);
        assertThat(again.path("warnings")).isEmpty();
        refused(merge(again, person(customer)), 409, "CUSTOMER_CLOSED");
    }

    @Test
    void notHidden() {
        JsonNode customer = customer("Asha", MOBILE);
        String call = CUSTOMERS + "/" + text(customer, "id") + "/hide";
        refused(saveNew(call, staff.token(), body(0, "reason", "Asked for it")), 403, "NOT_ALLOWED");
        refused(saveNew(call, shop.owner(), body(0)), 422, "REASON_NEEDED");
        refused(saveNew(call, shop.owner(), body(0, "reason", " ")), 422, "REASON_NEEDED");
        refused(saveNew(call, shop.owner(), fields("reason", "Asked for it")), 400, "FIELD_INVALID");
        done(call("PATCH", CUSTOMERS + "/" + text(customer, "id"), staff.token(), body(0, "email", "a@example.com")), 200);
        refused(hide(customer), 409, "VERSION_CHANGED");
        refused(saveNew(CUSTOMERS + "/" + UUID.randomUUID() + "/hide", shop.owner(), body(0, "reason", "Asked for it")), 404, "NOT_FOUND");
        assertThat(text(person(customer), "name")).isEqualTo("Asha");

        JsonNode duplicate = customer("Asha H", null);
        merged(customer, duplicate);
        refused(hide(person(duplicate)), 409, "CUSTOMER_CLOSED");
    }

    @Test
    void sentTwice() {
        JsonNode customer = customer("Asha", MOBILE);
        UUID key = UUID.randomUUID();
        String call = CUSTOMERS + "/" + text(customer, "id") + "/hide";
        Response first = save(call, shop.owner(), key, body(0, "reason", "Asked for it"));
        done(first, 200);
        Response second = save(call, shop.owner(), key, body(0, "reason", "Asked for it"));
        done(second, 200);
        assertThat(second.json()).isEqualTo(first.json());
        assertThat(audit(shop.id())).filteredOn(a -> a.action().equals("CUSTOMER_HIDDEN")).hasSize(1);
    }
}
