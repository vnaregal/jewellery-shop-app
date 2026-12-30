package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What a customer ordered and what is owed (FR-CUS-02). */
class CustomerPageTest extends DirectoryTest {

    private JsonNode jobs(JsonNode customer, String query) {
        Response r = call("GET", CUSTOMERS + "/" + text(customer, "id") + "/jobs" + query, staff.token(), null);
        done(r, 200);
        return r.json();
    }

    private void owed(JsonNode customer, String owes, String dueLater, String shopOwes) {
        JsonNode money = person(customer).path("money");
        assertThat(text(money, "owes")).isEqualTo(owes);
        assertThat(text(money, "dueLater")).isEqualTo(dueLater);
        assertThat(text(money, "shopOwes")).isEqualTo(shopOwes);
    }

    private void isRow(JsonNode row, JsonNode order, String status, String total, String due, boolean estimated) {
        assertThat(text(row, "id")).isEqualTo(text(order, "id"));
        assertThat(text(row, "type")).isEqualTo("ORDER");
        assertThat(text(row, "number")).isEqualTo(text(read(order), "number"));
        assertThat(text(row, "status")).isEqualTo(status);
        assertThat(text(row, "businessDate")).isEqualTo(today().toString());
        assertThat(text(row, "total")).isEqualTo(total);
        assertThat(text(row, "due")).isEqualTo(due);
        assertThat(row.path("estimated").asBoolean(!estimated)).isEqualTo(estimated);
    }

    @Test
    void money() {
        JsonNode customer = customer("Asha", null, "address", "Gokul Road");
        JsonNode draft = orderFor(customer);
        JsonNode withAdvance = book(orderFor(customer));
        paid(withAdvance, "UPI", "20000");
        JsonNode ready = finish(book(orderFor(customer)));
        billed(ready, "123534.00");
        JsonNode onCredit = finish(book(orderFor(customer)));
        billed(onCredit, "123534.00");
        paid(onCredit, "UPI", "23534");
        done(deliver(onCredit, shop.owner(), "approvedCredit", "100000"), 200);
        JsonNode overpaid = book(orderFor(customer));
        paid(overpaid, "UPI", "130000", "acknowledge", List.of("MORE_THAN_DUE"));
        JsonNode cancelled = book(orderFor(customer));
        paid(cancelled, "UPI", "5000");
        done(saveNew(path(cancelled) + "/cancel", shop.owner(), body(read(cancelled).path("version").asInt(), "reason", "Not wanted",
                "refundAmount", "0", "keepAmount", "5000")), 200);
        customer("Somebody else", null);

        // 118862 - 20000 = 98862, and 98862 + 123534 = 222396. 130000 - 118862 = 11138.
        owed(customer, "100000.00", "222396.00", "11138.00");
        JsonNode rows = jobs(customer, "").path("items");
        assertThat(rows).hasSize(6);
        isRow(rows.path(0), cancelled, "CANCELLED", "0.00", "0.00", true);
        isRow(rows.path(1), overpaid, "BOOKED", "118862.00", "-11138.00", true);
        isRow(rows.path(2), onCredit, "DELIVERED", "123534.00", "100000.00", false);
        isRow(rows.path(3), ready, "READY", "123534.00", "123534.00", false);
        isRow(rows.path(4), withAdvance, "BOOKED", "118862.00", "98862.00", true);
        isRow(rows.path(5), draft, "DRAFT", "118862.00", null, true);
    }

    /** The refund did not arrive. The order is over, and the shop still has the money. */
    @Test
    void refundOfACancelledOrderReversed() {
        JsonNode customer = customer("Asha", null);
        JsonNode order = book(orderFor(customer));
        paid(order, "UPI", "5000");
        done(saveNew(path(order) + "/cancel", shop.owner(), body(read(order).path("version").asInt(), "reason", "Not wanted",
                "refundAmount", "5000", "keepAmount", "0", "refundMethod", "UPI")), 200);
        owed(customer, "0.00", "0.00", "0.00");
        String refund = text(call("GET", PAYMENTS + "?jobId=" + text(order, "id"), staff.token(), null).json(), "items", "0", "id");
        done(saveNew(PAYMENTS + "/" + refund + "/reverse", shop.owner(), fields("reason", "It came back")), 201);
        owed(customer, "0.00", "0.00", "5000.00");
    }

    @Test
    void nothingYet() {
        JsonNode customer = customer("Asha", null);
        owed(customer, "0.00", "0.00", "0.00");
        assertThat(jobs(customer, "").path("items")).isEmpty();
        JsonNode duplicate = customer("Asha H", null);
        book(orderFor(duplicate));
        owed(duplicate, "0.00", "118862.00", "0.00");
        JsonNode answer = merged(customer, duplicate);
        assertThat(text(answer, "money", "dueLater")).isEqualTo("118862.00");
        owed(customer, "0.00", "118862.00", "0.00");
        owed(duplicate, "0.00", "0.00", "0.00");
        assertThat(jobs(duplicate, "").path("items")).isEmpty();
    }

    @Test
    void pages() {
        JsonNode customer = customer("Asha", null);
        List<String> orders = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            orders.add(text(orderFor(customer), "id"));
        }
        Collections.reverse(orders);
        JsonNode page = jobs(customer, "?limit=2");
        List<String> shown = new ArrayList<>(each(page.path("items"), "id"));
        orderFor(customer);
        while (!page.path("nextCursor").isNull()) {
            page = jobs(customer, "?limit=2&cursor=" + text(page, "nextCursor"));
            shown.addAll(each(page.path("items"), "id"));
        }
        assertThat(shown).isEqualTo(orders);

        String path = CUSTOMERS + "/" + text(customer, "id") + "/jobs";
        refused(call("GET", path + "?cursor=BAD", staff.token(), null), 400, "FIELD_INVALID");
        refused(call("GET", path + "?limit=101", staff.token(), null), 400, "FIELD_INVALID");
    }
}
