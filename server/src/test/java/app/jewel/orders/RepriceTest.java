package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RepriceTest extends OrderTest {

    private Response reprice(JsonNode order, Object... fields) {
        return change(order, 0, "/reprice", shop.owner(), fields);
    }

    @Test
    void newRate() {
        JsonNode o = book(draft(item(), item()));
        refused(change(o, 0, "/reprice", staff.token(), "newRate", "9500", "reason", "Old customer"), 403, "NOT_ALLOWED");
        refused(reprice(o, "newRate", "9500"), 422, "REASON_NEEDED");
        refused(reprice(o, "newRate", "0", "reason", "x"), 400, "FIELD_INVALID");
        UUID rateId = lockedRateId(o);
        Response r = reprice(o, "newRate", "9500", "reason", "Old customer");
        done(r, 200);
        JsonNode i = r.json().path("items").path(0);
        assertThat(text(i, "lockedRate")).isEqualTo("9500.00");
        assertThat(text(i, "lockedAt")).isEqualTo(text(o, "items", "0", "lockedAt"));
        assertThat(each(i.path("estimates"), "price", "rate")).containsExactly("10000.00", "9500.00");
        assertThat(text(i, "estimates", "1", "reason")).isEqualTo("Old customer");
        assertThat(text(i, "price", "total")).isEqualTo("113300.00");
        assertThat(text(r.json(), "balance", "billTotal")).isEqualTo("232162.00");
        assertThat(lockedRateId(o)).isEqualTo(rateId);
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action() + " " + a.reason()).isEqualTo("REPRICED Old customer");
        assertThat(text(a.before(), "lockedRate") + " " + text(a.after(), "lockedRate")).isEqualTo("10000.00 9500.00");
        assertThat(reprice(r.json(), "newRate", "9500", "reason", "Again").json()).isEqualTo(r.json());
    }

    private UUID lockedRateId(JsonNode order) {
        return db.sql("select locked_rate_id from order_item where id = :id")
                .param("id", UUID.fromString(text(order, "items", "0", "id"))).query(UUID.class).single();
    }

    @Test
    void aBigChange() {
        JsonNode o = book(draft(item()));
        Response r = reprice(o, "newRate", "11001", "reason", "Mistake");
        refused(r, 422, "RATE_UNUSUAL");
        assertThat(text(r.json(), "params", "lastRate")).isEqualTo("10000.00");
        done(reprice(o, "newRate", "11001", "reason", "Mistake", "confirmBigChange", true), 200);
        done(reprice(book(draft(item())), "newRate", "11000", "reason", "Mistake"), 200);
    }

    @Test
    void aFinishedItem() {
        JsonNode o = book(draft(item()));
        ready(o, 0);
        Response r = reprice(read(o), "newRate", "9500", "reason", "Old customer");
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "finalPrice", "total")).isEqualTo("113300.00");
        assertThat(text(r.json(), "status") + " " + text(r.json(), "balance", "billTotal")).isEqualTo("READY 113300.00");
    }

    @Test
    void refusedOrders() {
        refused(reprice(draft(item()), "newRate", "9500", "reason", "x"), 409, "STEP_NOT_ALLOWED");
        JsonNode o = book(draft(item(), item()));
        JsonNode next = change(o, 0, "/cancel", staff.token(), "reason", "No").json();
        refused(reprice(next, "newRate", "9500", "reason", "x"), 409, "STEP_NOT_ALLOWED");
    }
}
