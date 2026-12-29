package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What is on a bill cannot change until the owner cancels the bill. */
class ActiveBillTest extends BillingTest {

    @Test
    void nothingChanges() {
        JsonNode o = finished();
        JsonNode b = billed(o, "123534.00");
        JsonNode now = read(o);
        assertThat(text(now, "bill", "id")).isEqualTo(text(b, "id"));
        assertThat(text(now, "bill", "number")).isEqualTo(text(b, "number"));
        assertThat(text(now, "bill", "total")).isEqualTo("123534.00");
        assertThat(text(now, "retainedAmount")).isEqualTo("0.00");

        Map<String, Function<String, Response>> calls = new LinkedHashMap<>();
        calls.put("add an item", t -> {
            var body = item();
            body.put("version", now.path("version").asInt());
            return saveNew(path(o) + "/items", t, body);
        });
        calls.put("details", t -> call("PATCH", path(o) + "/items/" + text(now, "items", "0", "id"), t,
                body(now.path("items").path(0).path("version").asInt(), "designNotes", "New", "huid", "AB12CD")));
        calls.put("estimate", t -> change(now, 0, "/estimates", t, "grossWeight", "11"));
        calls.put("give work", t -> change(now, 0, "/assign", t, "goldsmithId", ravi.id().toString()));
        calls.put("a note", t -> change(now, 0, "/progress", t, "note", "Polished"));
        calls.put("final weights", t -> change(now, 0, "/complete", t, "grossWeight", "11"));
        calls.put("cancel the item", t -> change(now, 0, "/cancel", t, "reason", "No"));
        calls.put("cancel the order", t -> saveNew(path(o) + "/cancel", t, body(now.path("version").asInt(), "reason", "No")));
        calls.forEach((name, call) -> {
            for (String token : List.of(shop.owner(), staff.token())) {
                Response r = call.apply(token);
                assertThat(r.status() + r.code()).as(name + r.body()).isEqualTo("409BILL_ACTIVE");
            }
        });
        refused(change(now, 0, "/reprice", shop.owner(), "newRate", "10100", "reason", "Old customer"), 409, "BILL_ACTIVE");
        refused(change(now, 0, "/progress", ravi.token(), "note", "Mine?"), 404, "NOT_FOUND");
        assertThat(read(o)).isEqualTo(now);
    }
}
