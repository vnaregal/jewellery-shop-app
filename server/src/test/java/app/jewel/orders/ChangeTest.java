package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ChangeTest extends OrderTest {

    private Response add(JsonNode order, Map<String, Object> item) {
        item.put("version", order.path("version").asInt());
        return saveNew(path(order) + "/items", staff.token(), item);
    }

    @Test
    void addItem() {
        JsonNode o = book(draft(item()));
        nextMorning();
        refused(add(o, item()), 409, "RATE_MISSING");
        rate("22K", "10300");
        Response r = add(o, item("description", "Second"));
        done(r, 201);
        JsonNode next = r.json();
        assertThat(each(next.path("items"), "lockedRate")).containsExactly("10000.00", "10300.00");
        assertThat(text(next, "items", "1", "lockedAt")).isEqualTo(clock.instant().toString());
        assertThat(text(next, "status")).isEqualTo("BOOKED");
        assertThat(audit(shop.id()).getLast().action()).isEqualTo("ITEM_ADDED");
        refused(add(o, item()), 409, "VERSION_CHANGED");
        refused(add(next, item("promisedOn", today().minusDays(1).toString())), 400, "DATE_IN_PAST");

        ready(next, 0);
        ready(next, 1);
        JsonNode finished = read(next);
        assertThat(text(finished, "status")).isEqualTo("READY");
        Response third = add(finished, item());
        done(third, 201);
        assertThat(text(third.json(), "status")).isEqualTo("IN_PROGRESS");
    }

    @Test
    void addItemNeedsABookedOrder() {
        refused(add(draft(item()), item()), 409, "STEP_NOT_ALLOWED");
    }

    @Test
    @SuppressWarnings("unchecked")
    void atMostThirtyItems() {
        JsonNode o = book(draft(Collections.nCopies(30, item()).toArray(Map[]::new)));
        refused(add(o, item()), 400, "FIELD_INVALID");
    }

    @Test
    void addedDiscountCountsWithTheOthers() {
        settings("staff_discount_limit = 1000");
        JsonNode o = book(draft(item("discountType", "AMOUNT", "discountValue", "600")));
        refused(add(o, item("discountType", "AMOUNT", "discountValue", "600")), 403, "DISCOUNT_LIMIT");
        done(add(o, item("discountType", "AMOUNT", "discountValue", "400")), 201);
    }

    @Test
    void estimate() {
        JsonNode o = book(draft(item()));
        nextMorning(); // no rate today: the locked one counts
        Response r = change(o, 0, "/estimates", staff.token(), "grossWeight", "10.900");
        done(r, 200);
        JsonNode next = r.json();
        assertThat(each(next.path("items").path(0).path("estimates"), "price", "total")).containsExactly("118862.00", "123534.08");
        assertThat(each(next.path("items").path(0).path("estimates"), "price", "rate")).containsOnly("10000.00");
        assertThat(text(next, "items", "0", "price", "total")).isEqualTo("123534.08");
        assertThat(text(next, "balance", "billTotal")).isEqualTo("123534.00");
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action()).isEqualTo("ESTIMATE_CHANGED");
        assertThat(text(a.before(), "total") + " " + text(a.after(), "total")).isEqualTo("118862.00 123534.08");

        int rows = count("price_calculation") + audit(shop.id()).size();
        Response same = change(next, 0, "/estimates", staff.token(), "grossWeight", "10.900");
        done(same, 200);
        assertThat(same.json()).isEqualTo(next);
        assertThat(count("price_calculation") + audit(shop.id()).size()).isEqualTo(rows);
        refused(change(o, 0, "/estimates", staff.token(), "grossWeight", "11"), 409, "VERSION_CHANGED");
    }

    @Test
    void estimateWithOtherCharges() {
        settings("staff_can_change_charges = true, staff_discount_limit = 1000");
        JsonNode o = book(draft(item()));
        refused(change(o, 0, "/estimates", staff.token(), "makingRate", "450"), 422, "REASON_NEEDED");
        refused(change(o, 0, "/estimates", staff.token(), "discountType", "AMOUNT", "discountValue", "1000.01"), 403, "DISCOUNT_LIMIT");
        Response r = change(o, 0, "/estimates", staff.token(), "makingRate", "450", "reason", "Old customer");
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "estimates", "1", "reason")).isEqualTo("Old customer");
        assertThat(audit(shop.id())).extracting(Audited::action).contains("CHARGES_CHANGED", "ESTIMATE_CHANGED");
        settings("staff_can_change_charges = false");
        refused(change(r.json(), 0, "/estimates", staff.token(), "makingRate", "500", "reason", "Back"), 403, "OWNER_ONLY");
    }

    @Test
    void estimateNeedsAnUnfinishedItem() {
        JsonNode draft = draft(item());
        refused(change(draft, 0, "/estimates", staff.token(), "grossWeight", "11"), 409, "STEP_NOT_ALLOWED");
        JsonNode o = book(draft);
        ready(o, 0);
        refused(change(read(o), 0, "/estimates", staff.token(), "grossWeight", "11"), 409, "STEP_NOT_ALLOWED");
    }

    private Response details(JsonNode order, Object... fields) {
        JsonNode item = order.path("items").path(0);
        return call("PATCH", path(order) + "/items/" + text(item, "id"), staff.token(), body(item.path("version").asInt(), fields));
    }

    @Test
    void details() {
        JsonNode o = book(draft(item("promisedOn", today().toString())));
        nextMorning();
        refused(details(o, "huid", "ABCDE"), 400, "FIELD_INVALID");
        refused(details(o, "promisedOn", today().minusDays(2).toString()), 400, "DATE_IN_PAST");
        // The date has passed, but only the note changes.
        Response r = details(o, "designNotes", "Hook clasp", "huid", "ab12cd");
        done(r, 200);
        JsonNode i = r.json().path("items").path(0);
        assertThat(text(i, "designNotes")).isEqualTo("Hook clasp");
        assertThat(text(i, "huid")).isEqualTo("AB12CD");
        assertThat(i.path("price")).isEqualTo(o.path("items").path(0).path("price"));
        assertThat(i.path("estimates").size()).isEqualTo(1);
        assertThat(r.json().path("version")).isEqualTo(o.path("version"));
        assertThat(details(r.json(), "huid", "AB12CD").json()).isEqualTo(r.json());
        refused(details(o, "designNotes", "Late"), 409, "VERSION_CHANGED");
        Response cleared = details(r.json(), "promisedOn", null, "huid", null);
        assertThat(cleared.json().path("items").path(0).path("promisedOn").isNull()).isTrue();
    }

    @Test
    void anItemOfAnotherOrder() {
        JsonNode a = book(draft(item()));
        JsonNode b = book(draft(item()));
        Response r = saveNew(path(a) + "/items/" + text(b, "items", "0", "id") + "/estimates", staff.token(),
                body(1, "grossWeight", "11"));
        refused(r, 404, "NOT_FOUND");
        assertThat(List.of(read(a), read(b))).isEqualTo(List.of(a, b));
        done(change(b, 0, "/estimates", staff.token(), "grossWeight", "11"), 200); // the same body is good for its own order
    }
}
