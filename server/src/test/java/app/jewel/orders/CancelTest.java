package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CancelTest extends OrderTest {

    private Response cancel(JsonNode order, Object... fields) {
        return saveNew(path(order) + "/cancel", staff.token(), body(order.path("version").asInt(), fields));
    }

    @Test
    void oneItem() {
        JsonNode o = book(draft(item(), item()));
        refused(change(o, 0, "/cancel", staff.token()), 422, "REASON_NEEDED");
        Response r = change(o, 0, "/cancel", staff.token(), "reason", "Bought elsewhere");
        done(r, 200);
        JsonNode next = r.json();
        assertThat(each(next.path("items"), "status")).containsExactly("CANCELLED", "PENDING");
        assertThat(text(next, "items", "0", "cancelReason")).isEqualTo("Bought elsewhere");
        assertThat(text(next, "balance", "billTotal")).isEqualTo("118862.00");
        assertThat(text(next, "status")).isEqualTo("BOOKED");
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action() + " " + a.reason()).isEqualTo("ITEM_CANCELLED Bought elsewhere");
        refused(change(next, 1, "/cancel", staff.token(), "reason", "All"), 409, "LAST_ITEM");
        refused(change(next, 0, "/cancel", staff.token(), "reason", "Again"), 409, "STEP_NOT_ALLOWED");
        refused(change(next, 0, "/estimates", staff.token(), "grossWeight", "11"), 409, "STEP_NOT_ALLOWED");
    }

    /** Otherwise the order would wait for ever for an item nobody makes. */
    @Test
    void theOnlyUnfinishedItem() {
        JsonNode o = book(draft(item(), item()));
        ready(o, 0);
        Response r = change(read(o), 1, "/cancel", staff.token(), "reason", "Not wanted");
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("READY");
    }

    @Test
    void draft() {
        JsonNode o = draft(item(), item());
        String kept = text(o, "items", "0", "id");
        JsonNode shorter = call("PATCH", path(o), staff.token(), body(1, "items", List.of(java.util.Map.of("id", kept)))).json();
        refused(cancel(shorter), 422, "REASON_NEEDED");
        Response r = cancel(shorter, "reason", "Only asking");
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("CANCELLED");
        assertThat(each(r.json().path("items"), "id")).containsExactly(kept); // not the one removed before
        assertThat(text(book(super.draft(item())), "number")).isEqualTo("ORD-1001");
    }

    @Test
    void wholeOrder() {
        for (int started = 0; started < 3; started++) { // BOOKED, IN_PROGRESS, READY
            JsonNode o = book(draft(item(), item()));
            String item = text(o, "items", "0", "id");
            db.sql("insert into assignment (tenant_id, job_id, order_item_id, goldsmith_id, assigned_by) values (:t, :j, :i, :g, :g)")
                    .param("t", shop.id()).param("j", UUID.fromString(text(o, "id"))).param("i", UUID.fromString(item))
                    .param("g", ravi.id()).update();
            for (int n = 0; n < started; n++) {
                ready(o, n);
            }
            JsonNode now = read(o);
            assertThat(text(now, "status")).isEqualTo(List.of("BOOKED", "IN_PROGRESS", "READY").get(started));
            Response r = cancel(now, "reason", "Bought elsewhere");
            done(r, 200);
            JsonNode next = r.json();
            assertThat(text(next, "status")).isEqualTo("CANCELLED");
            assertThat(text(next, "cancelReason")).isEqualTo("Bought elsewhere");
            assertThat(each(next.path("items"), "status")).containsOnly("CANCELLED");
            assertThat(next.path("items").path(0).path("goldsmithId").isNull()).isTrue();
            assertThat(text(next, "balance", "due")).isEqualTo("0.00");
            assertThat(audit(shop.id()).getLast().action()).isEqualTo("ORDER_CANCELLED");

            refused(cancel(next, "reason", "Again"), 409, "STEP_NOT_ALLOWED");
            refused(change(next, 0, "/estimates", staff.token(), "grossWeight", "11"), 409, "STEP_NOT_ALLOWED");
            refused(call("PATCH", path(next) + "/items/" + item, staff.token(),
                    body(next.path("items").path(0).path("version").asInt(), "designNotes", "x")), 409, "STEP_NOT_ALLOWED");
            var more = item();
            more.put("version", next.path("version").asInt());
            refused(saveNew(path(next) + "/items", staff.token(), more), 409, "STEP_NOT_ALLOWED");
        }
    }
}
