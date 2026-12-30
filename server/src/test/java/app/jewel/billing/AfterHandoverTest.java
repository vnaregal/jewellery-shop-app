package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A wrong bill found after the customer left: cancel it, correct the item, and bill again. */
class AfterHandoverTest extends BillingTest {

    private Response details(JsonNode order, String token, Object... fields) {
        JsonNode i = order.path("items").path(0);
        return call("PATCH", path(order) + "/items/" + text(i, "id"), token, body(i.path("version").asInt(), fields));
    }

    @Test
    void correctedAndBilledAgain() {
        JsonNode o = read(sold());
        refused(change(o, 0, "/complete", shop.owner(), "grossWeight", "10.500"), 409, "BILL_ACTIVE");
        refused(details(o, shop.owner(), "huid", "AB12CD"), 409, "BILL_ACTIVE");
        done(cancelBill(UUID.fromString(text(o, "bill", "id"))), 200);

        refused(change(o, 0, "/complete", staff.token(), "grossWeight", "10.500"), 403, "OWNER_ONLY");
        refused(details(o, staff.token(), "huid", "AB12CD"), 403, "OWNER_ONLY");
        done(change(o, 0, "/complete", shop.owner(), "grossWeight", "10.500"), 200);
        done(details(read(o), shop.owner(), "huid", "AB12CD", "description", "Rope chain, 20 inch"), 200);
        JsonNode now = read(o);
        assertThat(text(now, "status")).isEqualTo("DELIVERED");
        assertThat(text(now, "balance", "billTotal")).isEqualTo("118862.00");
        assertThat(each(now.path("events"), "newStatus")).last().isEqualTo("DELIVERED");

        JsonNode b = billed(now, "118862.00");
        assertThat(text(b, "lines", "0", "huid")).isEqualTo("AB12CD");
        assertThat(text(b, "lines", "0", "description")).isEqualTo("Rope chain, 20 inch");
        assertThat(text(b, "balance", "due")).isEqualTo("-4672.00");
        refused(deliver(now, staff.token()), 409, "STEP_NOT_ALLOWED");
    }

    /** There is no goldsmith and no date to keep any more. */
    @Test
    void notesAndDateStay() {
        JsonNode o = read(sold());
        done(cancelBill(UUID.fromString(text(o, "bill", "id"))), 200);
        refused(details(o, shop.owner(), "designNotes", "Heavier hook"), 409, "STEP_NOT_ALLOWED");
        refused(details(o, shop.owner(), "promisedOn", today().plusDays(5).toString()), 409, "STEP_NOT_ALLOWED");
        assertThat(read(o).path("items")).isEqualTo(o.path("items"));
        JsonNode i = o.path("items").path(0);
        done(details(o, shop.owner(), "designNotes", text(i, "designNotes"), "promisedOn", text(i, "promisedOn"), "huid", "AB12CD"), 200);
        assertThat(text(read(o), "items", "0", "huid")).isEqualTo("AB12CD");
    }

    @Test
    void nothingElse() {
        JsonNode o = read(sold());
        done(cancelBill(UUID.fromString(text(o, "bill", "id"))), 200);
        String owner = shop.owner();
        refused(change(o, 0, "/reprice", owner, "newRate", "10100", "reason", "Old customer"), 409, "STEP_NOT_ALLOWED");
        refused(change(o, 0, "/estimates", owner, "grossWeight", "11"), 409, "STEP_NOT_ALLOWED");
        refused(change(o, 0, "/assign", owner, "goldsmithId", ravi.id().toString()), 409, "STEP_NOT_ALLOWED");
        refused(change(o, 0, "/progress", owner, "note", "Late"), 409, "STEP_NOT_ALLOWED");
        refused(change(o, 0, "/cancel", owner, "reason", "No"), 409, "STEP_NOT_ALLOWED");
        refused(saveNew(path(o) + "/cancel", owner, body(o.path("version").asInt(), "reason", "No")), 409, "STEP_NOT_ALLOWED");
        var more = item();
        more.put("version", o.path("version").asInt());
        refused(saveNew(path(o) + "/items", owner, more), 409, "STEP_NOT_ALLOWED");
        assertThat(text(read(o), "status")).isEqualTo("DELIVERED");
    }
}
