package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One order from the estimate to READY, where the answer of every save is lost once and the app sends it again (AC-14). */
class WholeOrderTest extends OrderTest {

    private static final List<String> TABLES = List.of("job", "order_item", "price_calculation", "estimate_version",
            "progress_event", "assignment", "audit_log", "request_key", "number_series");

    private Map<String, Integer> rows() {
        Map<String, Integer> out = new LinkedHashMap<>();
        TABLES.forEach(t -> out.put(t, count(t)));
        return out;
    }

    private JsonNode twice(String path, String token, int status, Object body) {
        UUID key = UUID.randomUUID();
        Response first = save(path, token, key, body);
        done(first, status);
        Map<String, Integer> rows = rows();
        Response again = save(path, token, key, body);
        done(again, status);
        assertThat(again.json()).as(path).isEqualTo(first.json());
        assertThat(rows()).as(path).isEqualTo(rows);
        refused(save(path, token, key, fields("version", 99)), 409, "KEY_REUSED");
        return first.json();
    }

    private JsonNode itemTwice(JsonNode o, int item, String call, String token, Object... more) {
        JsonNode i = o.path("items").path(item);
        return twice(path(o) + "/items/" + text(i, "id") + call, token, 200, body(i.path("version").asInt(), more));
    }

    @Test
    void everySaveSentTwice() {
        JsonNode o = twice(ORDERS, staff.token(), 201,
                fields("customerId", customer.toString(), "items", List.of(item(), item("description", "Second"))));
        o = twice(path(o) + "/confirm", staff.token(), 200, body(1, "expectedTotal", "237724.00"));
        Map<String, Object> added = item("description", "Third");
        added.put("version", o.path("version").asInt());
        o = twice(path(o) + "/items", staff.token(), 201, added);
        o = itemTwice(o, 1, "/cancel", staff.token(), "reason", "Not wanted");
        o = itemTwice(o, 0, "/estimates", staff.token(), "grossWeight", "10.900");
        o = itemTwice(o, 0, "/reprice", shop.owner(), "newRate", "10100", "reason", "Agreed");
        for (int i : new int[] {0, 2}) {
            o = itemTwice(o, i, "/progress", staff.token(), "newStatus", "IN_PROGRESS");
            o = itemTwice(o, i, "/progress", staff.token(), "newStatus", "QUALITY_CHECK");
            o = itemTwice(o, i, "/complete", staff.token(), "grossWeight", "10.900", "huid", "AB12CD");
        }
        assertThat(text(o, "status")).isEqualTo("READY");
        assertThat(each(o.path("items"), "status")).containsExactly("READY", "CANCELLED", "READY");
        assertThat(read(o)).isEqualTo(o);
        o = twice(path(o) + "/cancel", staff.token(), 200, body(o.path("version").asInt(), "reason", "Moved away"));
        assertThat(text(o, "status") + " " + text(o, "balance", "billTotal")).isEqualTo("CANCELLED 0.00");
    }

    /** AC-15: an order that was booked in time can still be finished, also with one more item. */
    @Test
    void afterThePlanEnded() {
        JsonNode o = book(draft(item()));
        JsonNode draft = draft(item());
        planUntil(today().minusDays(1));
        refused(create(staff.token(), item()), 403, "PLAN_EXPIRED");
        refused(confirm(draft, "118862.00"), 403, "PLAN_EXPIRED");
        Map<String, Object> added = item();
        added.put("version", o.path("version").asInt());
        o = twice(path(o) + "/items", staff.token(), 201, added);
        for (int i : new int[] {0, 1}) {
            o = itemTwice(o, i, "/progress", staff.token(), "newStatus", "IN_PROGRESS");
            o = itemTwice(o, i, "/progress", staff.token(), "newStatus", "QUALITY_CHECK");
            o = itemTwice(o, i, "/complete", staff.token(), "grossWeight", "10.500");
        }
        assertThat(text(o, "status")).isEqualTo("READY");
    }
}
