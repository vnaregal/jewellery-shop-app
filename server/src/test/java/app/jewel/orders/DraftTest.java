package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DraftTest extends OrderTest {

    private Response patch(JsonNode order, Object... fields) {
        return call("PATCH", path(order), staff.token(), body(order.path("version").asInt(), fields));
    }

    private JsonNode patched(JsonNode order, Object... fields) {
        Response r = patch(order, fields);
        done(r, 200);
        return r.json();
    }

    @Test
    void create() {
        Map<String, Object> wanted = fields("customerId", customer.toString(), "items",
                List.of(item("designNotes", "Like the photo\nbut longer", "promisedOn", today().toString())));
        UUID key = UUID.randomUUID();
        Response r = save(ORDERS, staff.token(), key, wanted);
        done(r, 201);
        JsonNode o = r.json();
        assertThat(text(o, "status")).isEqualTo("DRAFT");
        assertThat(o.path("number").isNull()).isTrue();
        assertThat(o.path("rateLocked").asBoolean()).isFalse();
        assertThat(text(o, "customerName")).startsWith("Customer");
        assertThat(text(o, "balance", "billTotal")).isEqualTo("118862.00");
        assertThat(text(o, "balance", "due")).isEqualTo("118862.00");
        JsonNode i = o.path("items").path(0);
        assertThat(text(i, "category")).isEqualTo("Chain");
        assertThat(text(i, "carat")).isEqualTo("22K");
        assertThat(text(i, "designNotes")).isEqualTo("Like the photo\nbut longer");
        assertThat(text(i, "status")).isEqualTo("PENDING");
        assertThat(i.path("lockedRate").isNull()).isTrue();
        assertThat(text(i, "price", "total")).isEqualTo("118862.00");
        assertThat(i.path("estimates").size()).isEqualTo(1);

        assertThat(save(ORDERS, staff.token(), key, wanted).json()).isEqualTo(o);
        assertThat(count("job")).isEqualTo(1);
        assertThat(read(o)).isEqualTo(o);
    }

    @Test
    void changeDraft() {
        JsonNode o = draft(item(), item("description", "Second"));
        String first = text(o, "items", "0", "id");
        String second = text(o, "items", "1", "id");
        assertThat(text(o, "balance", "billTotal")).isEqualTo("237724.00");

        // Only a note: no new price.
        JsonNode noted = patched(o, "items", List.of(Map.of("id", first, "designNotes", "Hook clasp"), Map.of("id", second)));
        assertThat(text(noted, "items", "0", "designNotes")).isEqualTo("Hook clasp");
        assertThat(noted.path("items").path(0).path("estimates").size()).isEqualTo(1);
        assertThat(noted.path("version").asInt()).isEqualTo(o.path("version").asInt() + 1);

        // Nothing: no new version.
        assertThat(patched(noted, "items", List.of(Map.of("id", first), Map.of("id", second)))).isEqualTo(noted);

        // A weight changed, the second one left out, and one added.
        JsonNode next = patched(noted, "items", List.of(Map.of("id", first, "grossWeight", "10.900"), item("description", "Third")));
        assertThat(each(next.path("items"), "description")).containsExactly("Rope chain", "Third");
        assertThat(each(next.path("items").path(0).path("estimates"), "price", "total")).containsExactly("118862.00", "123534.08");
        assertThat(text(next, "balance", "billTotal")).isEqualTo("242396.00");
        assertThat(db.sql("select status from order_item where id = :id").param("id", UUID.fromString(second))
                .query(String.class).single()).isEqualTo("CANCELLED");

        // The removed one cannot come back, and an item of another order cannot come in.
        String other = text(draft(item()), "items", "0", "id");
        for (String id : List.of(second, other)) {
            refused(patch(next, "items", List.of(Map.of("id", first), Map.of("id", id))), 404, "NOT_FOUND");
        }
        refused(patch(next, "items", List.of(Map.of("id", first), Map.of("id", first))), 400, "FIELD_INVALID");
        refused(patch(noted, "items", List.of(Map.of("id", first))), 409, "VERSION_CHANGED");
        assertThat(read(next)).isEqualTo(next);
    }

    @Test
    void anotherCustomer() {
        UUID kavitha = fx.customer(shop.id());
        JsonNode o = patched(draft(item()), "customerId", kavitha.toString());
        assertThat(text(o, "customerId")).isEqualTo(kavitha.toString());
        assertThat(o.path("items").path(0).path("estimates").size()).isEqualTo(1);
    }

    @Test
    void newDayRate() {
        JsonNode o = draft(item(), item());
        nextMorning();
        refused(patch(o, "items", List.of()), 400, "FIELD_INVALID");
        refused(patch(o), 409, "RATE_MISSING");
        rate("22K", "10300");
        List<Object> items = new ArrayList<>();
        each(o.path("items"), "id").forEach(id -> items.add(Map.of("id", id, "designNotes", "Note")));
        JsonNode next = patched(o, "items", items);
        assertThat(each(next.path("items"), "price", "rate")).containsExactly("10300.00", "10300.00");
        assertThat(next.path("items").path(1).path("estimates").size()).isEqualTo(2);
    }

    /** The usual charges stay those of the time the item was added. */
    @Test
    void changedOrnamentType() {
        JsonNode o = draft(item());
        db.sql("update category set making_rate = 900, active = false where id = :id").param("id", chain).update();
        String id = text(o, "items", "0", "id");
        JsonNode next = patched(o, "items", List.of(Map.of("id", id, "grossWeight", "10.900")));
        assertThat(text(next, "items", "0", "price", "makingRate")).isEqualTo("500.00");
        refused(patch(next, "items", List.of(Map.of("id", id, "makingRate", "900"))), 403, "OWNER_ONLY");
    }

    @Test
    void refusedDrafts() {
        refused(create(staff.token(), item("promisedOn", today().minusDays(1).toString())), 400, "DATE_IN_PAST");
        done(create(staff.token(), item("promisedOn", today().toString())), 201);
        Response noText = create(staff.token(), item("description", " ", "id", UUID.randomUUID().toString()));
        refused(noText, 400, "FIELD_INVALID");
        assertThat(noText.json().path("fields").propertyNames()).containsExactlyInAnyOrder("items[0].description", "items[0].id");

        UUID merged = fx.customer(shop.id());
        db.sql("update customer set merged_into_id = :into where id = :id").param("into", customer).param("id", merged).update();
        for (UUID bad : List.of(merged, UUID.randomUUID(), fx.customer(fx.shop()))) {
            Response r = save(ORDERS, staff.token(), UUID.randomUUID(), Map.of("customerId", bad.toString(), "items", List.of(item())));
            refused(r, 400, "FIELD_INVALID");
            assertThat(r.json().path("fields").propertyNames()).containsExactly("customerId");
        }

        db.sql("update carat set active = false where id = :id").param("id", carat("22K")).update();
        db.sql("update category set active = false where id = :id").param("id", chain).update();
        Response off = create(staff.token(), item());
        refused(off, 400, "FIELD_INVALID");
        assertThat(off.json().path("fields").propertyNames()).containsExactlyInAnyOrder("items[0].categoryId", "items[0].caratId");
    }

    @Test
    void discountOfTheWholeDraft() {
        settings("staff_discount_limit = 1000");
        JsonNode o = draft(item("discountType", "AMOUNT", "discountValue", "600"), item());
        String first = text(o, "items", "0", "id");
        String second = text(o, "items", "1", "id");
        refused(patch(o, "items", List.of(Map.of("id", first), Map.of("id", second, "discountType", "AMOUNT",
                "discountValue", "600"))), 403, "DISCOUNT_LIMIT");
    }

    /** AC-15 */
    @Test
    void planEnded() {
        JsonNode o = draft(item());
        planUntil(today().minusDays(1));
        refused(create(staff.token(), item()), 403, "PLAN_EXPIRED");
        patched(o, "items", List.of(Map.of("id", text(o, "items", "0", "id"), "designNotes", "Still possible")));
        assertThat(count("job")).isEqualTo(1);
    }

    @Test
    void changedChargesAreAudited() {
        done(create(shop.owner(), item("makingRate", "450", "reason", "Old customer")), 201);
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action()).isEqualTo("CHARGES_CHANGED");
        assertThat(text(a.before(), "makingRate")).isEqualTo("500.00");
        assertThat(text(a.after(), "makingRate")).isEqualTo("450.00");
        assertThat(a.reason()).isEqualTo("Old customer");
        assertThat(a.byMember()).isEqualTo(shop.ownerId());
    }

    /** Two screens with the same draft: the older one must not undo what the other saved. */
    @Test
    void oldScreenAfterAnItemCall() {
        JsonNode o = draft(item());
        JsonNode i = o.path("items").path(0);
        done(call("PATCH", path(o) + "/items/" + text(i, "id"), shop.owner(),
                body(i.path("version").asInt(), "designNotes", "Hook clasp")), 200);
        refused(patch(o, "items", List.of(Map.of("id", text(i, "id"), "designNotes", "Old notes"))), 409, "VERSION_CHANGED");
        assertThat(text(read(o), "items", "0", "designNotes")).isEqualTo("Hook clasp");
    }
}
