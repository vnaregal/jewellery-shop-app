package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class HandoverTest extends BillingTest {

    @Test
    void paidInFull() {
        JsonNode o = booked();
        done(change(o, 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 200);
        o = finish(read(o));
        assertThat(call("GET", API + "/jobs/assigned", ravi.token(), null).json().path("items")).hasSize(1);
        billed(o, "123534.00");
        paid(o, "UPI", "123534");
        Response r = deliver(o, staff.token());
        done(r, 200);
        JsonNode now = r.json();
        assertThat(text(now, "status")).isEqualTo("DELIVERED");
        assertThat(text(now, "delivery", "recipient")).isEqualTo("Asha, her sister");
        assertThat(text(now, "delivery", "creditAmount")).isEqualTo("0.00");
        assertThat(now.path("delivery").path("creditApprovedBy").isNull()).isTrue();
        assertThat(text(now, "delivery", "by")).isNotBlank();
        assertThat(now.path("billNeeded").asBoolean(true)).isFalse();
        assertThat(each(now.path("events"), "newStatus")).last().isEqualTo("DELIVERED");
        assertThat(db.sql("select closed_at is not null from job where id = cast(:j as uuid)").param("j", text(o, "id"))
                .query(Boolean.class).single()).isTrue();
        assertThat(call("GET", API + "/jobs/assigned", ravi.token(), null).json().path("items")).isEmpty();
        refused(deliver(o, staff.token()), 409, "STEP_NOT_ALLOWED");
        assertThat(audit(shop.id())).noneMatch(a -> a.toString().contains("Asha"));
    }

    @Test
    void lessThanOneRupee() {
        JsonNode o = finished();
        billed(o, "123534.00");
        paid(o, "UPI", "123533");
        Response r = deliver(o, staff.token());
        refused(r, 409, "BALANCE_DUE");
        assertThat(text(r.json(), "params", "due")).isEqualTo("1.00");
        paid(o, "UPI", "0.01");
        done(deliver(o, staff.token()), 200);
        assertThat(text(read(o), "delivery", "creditAmount")).isEqualTo("0.00");
        assertThat(due(o)).isEqualTo("0.99");
    }

    @Test
    void onCredit() {
        JsonNode o = finished();
        billed(o, "123534.00");
        paid(o, "UPI", "23534");
        refused(deliver(o, shop.owner()), 409, "BALANCE_DUE");
        refused(deliver(o, staff.token(), "approveCredit", true), 403, "OWNER_ONLY");
        done(deliver(o, shop.owner(), "approveCredit", true), 200);
        JsonNode now = read(o);
        assertThat(text(now, "delivery", "creditAmount")).isEqualTo("100000.00");
        assertThat(text(now, "delivery", "creditApprovedBy")).isNotBlank();
        assertThat(text(audit(shop.id()).getLast().after(), "credit")).isEqualTo("100000.00");
        assertThat(text(paid(o, "UPI", "100000"), "balance", "due")).isEqualTo("0.00");
    }

    @Test
    void whenItIsNotPossible() {
        refused(deliver(booked(), staff.token()), 409, "STEP_NOT_ALLOWED");
        JsonNode o = finished();
        refused(deliver(o, shop.owner(), "approveCredit", true), 409, "BILL_NEEDED");
        billed(o, "123534.00");
        refused(deliver(o, shop.owner(), "recipient", " "), 400, "FIELD_INVALID");
        refused(deliver(o, shop.owner(), "version", 0), 409, "VERSION_CHANGED");
        assertThat(count("delivery")).isZero();
        done(gold(o, staff.token(), "grossWeight", "20"), 201); // the shop owes money now
        done(deliver(o, staff.token()), 200);
    }

    private List<String> listed(String query) {
        Response r = call("GET", ORDERS + "?" + query, staff.token(), null);
        done(r, 200);
        return each(r.json().path("items"), "id");
    }

    @Test
    void ordersWithoutTheirBill() {
        JsonNode sold = sold();
        JsonNode ready = finished();
        JsonNode bill = billed(ready, "123534.00");
        done(cancelBill(bill), 200);
        assertThat(listed("status=DELIVERED")).containsExactly(text(sold, "id"));
        assertThat(listed("billNeeded=true")).isEmpty();
        done(cancelBill(UUID.fromString(text(read(sold), "bill", "id"))), 200);
        assertThat(listed("billNeeded=true")).containsExactly(text(sold, "id"));
        assertThat(listed("billNeeded=true&status=READY")).isEmpty();
        assertThat(read(sold).path("billNeeded").asBoolean()).isTrue();
        assertThat(read(ready).path("billNeeded").asBoolean(true)).isFalse();
        JsonNode rows = call("GET", ORDERS, staff.token(), null).json().path("items");
        assertThat(each(rows, "billNeeded")).containsExactly("false", "true");
        billed(sold, "123534.00");
        assertThat(listed("billNeeded=true")).isEmpty();
    }
}
