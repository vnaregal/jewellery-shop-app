package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class OrderListTest extends OrderTest {

    private JsonNode list(String query) {
        Response r = call("GET", ORDERS + query, staff.token(), null);
        done(r, 200);
        return r.json();
    }

    private List<String> ids(String query) {
        return each(list(query).path("items"), "id");
    }

    private static String id(JsonNode order) {
        return text(order, "id");
    }

    /** Each order a second after the one before, so that newest first is clear. */
    private JsonNode next(JsonNode order) {
        clock.advance(Duration.ofSeconds(1));
        return order;
    }

    @Test
    void oneLine() {
        JsonNode o = draft(item("promisedOn", today().plusDays(5).toString()), item("promisedOn", today().plusDays(2).toString()),
                item());
        Response r = call("PATCH", path(o), staff.token(), body(o.path("version").asInt(), "items",
                List.of(Map.of("id", text(o, "items", "0", "id")), Map.of("id", text(o, "items", "1", "id")))));
        done(r, 200);
        JsonNode row = list("").path("items").path(0);
        assertThat(id(row)).isEqualTo(id(o));
        assertThat(row.path("number").isNull()).isTrue();
        assertThat(text(row, "status") + " " + text(row, "total")).isEqualTo("DRAFT 237724.00");
        assertThat(text(row, "customerName")).startsWith("Customer");
        assertThat(row.path("itemCount").asInt()).isEqualTo(2); // the one removed from the draft does not count
        assertThat(text(row, "nextPromisedOn")).isEqualTo(today().plusDays(2).toString());
        assertThat(row.path("rateLocked").asBoolean()).isFalse();
        assertThat(row.path("overdue").asBoolean()).isFalse();

        book(r.json());
        row = list("").path("items").path(0);
        assertThat(text(row, "number")).isEqualTo("ORD-1001");
        assertThat(row.path("rateLocked").asBoolean()).isTrue();
    }

    @Test
    void filters() {
        String soon = today().plusDays(1).toString();
        JsonNode draft = next(draft(item("promisedOn", soon)));
        JsonNode late = next(book(draft(item("promisedOn", soon))));
        JsonNode lateToo = next(book(draft(item("promisedOn", soon), item())));
        JsonNode undated = next(book(draft(item())));
        for (JsonNode o : List.of(late, undated)) {
            done(change(o, 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 200);
        }
        done(change(lateToo, 1, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        later(Duration.ofDays(2));

        assertThat(ids("")).containsExactly(id(undated), id(lateToo), id(late), id(draft));
        assertThat(ids("?status=DRAFT")).containsExactly(id(draft));
        assertThat(ids("?status=CANCELLED")).isEmpty();
        assertThat(ids("?overdue=true")).containsExactly(id(lateToo), id(late));
        assertThat(ids("?overdue=false")).hasSize(4);
        assertThat(ids("?goldsmithId=" + ravi.id())).containsExactly(id(undated), id(late));
        assertThat(ids("?goldsmithId=" + UUID.randomUUID())).isEmpty();
        assertThat(ids("?status=BOOKED&overdue=true&goldsmithId=" + ravi.id())).containsExactly(id(late));
        assertThat(ids("?status=IN_PROGRESS&overdue=true")).containsExactly(id(lateToo));
        assertThat(ids("?status=DRAFT&overdue=true")).isEmpty();

        // Finished work is not late, also when the rest of the order goes on.
        ready(lateToo, 0);
        assertThat(ids("?overdue=true")).containsExactly(id(late));
        refused(call("GET", ORDERS + "?status=BAD", staff.token(), null), 400, "FIELD_INVALID");
        refused(call("GET", ORDERS + "?cursor=BAD", staff.token(), null), 400, "FIELD_INVALID");
        refused(call("GET", ORDERS + "?limit=0", staff.token(), null), 400, "FIELD_INVALID");
    }

    /** Overdue starts with the day after the promised one, in India. */
    @Test
    void midnight() {
        JsonNode o = book(draft(item("promisedOn", today().toString())));
        Duration toMidnight = Duration.between(clock.instant().atZone(INDIA).toLocalTime(), LocalTime.of(23, 59));
        if (!toMidnight.isNegative()) {
            later(toMidnight);
        }
        assertThat(ids("?overdue=true")).isEmpty();
        assertThat(list("").path("items").path(0).path("overdue").asBoolean()).isFalse();
        later(Duration.ofMinutes(2));
        assertThat(ids("?overdue=true")).containsExactly(id(o));
        assertThat(list("").path("items").path(0).path("overdue").asBoolean()).isTrue();
    }

    @Test
    void pagesWhileOrdersAreAdded() {
        JsonNode first = next(draft(item()));
        JsonNode second = next(draft(item()));
        JsonNode third = next(draft(item()));
        JsonNode page = list("?limit=1");
        assertThat(each(page.path("items"), "id")).containsExactly(id(third));
        next(draft(item()));
        page = list("?limit=1&cursor=" + text(page, "nextCursor"));
        assertThat(each(page.path("items"), "id")).containsExactly(id(second));
        next(draft(item()));
        page = list("?limit=1&cursor=" + text(page, "nextCursor"));
        assertThat(each(page.path("items"), "id")).containsExactly(id(first));
        assertThat(page.path("nextCursor").isNull()).isTrue();
    }
}
