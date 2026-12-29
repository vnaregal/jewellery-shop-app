package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class GoldsmithTest extends OrderTest {

    private static final String ASSIGNED = API + "/jobs/assigned";
    private static final Pattern NOT_THEIRS =
            Pattern.compile("(?i)price|rate|total|charge|discount|customer|reason|making|value|wastage|balance");

    private JsonNode give(JsonNode order, int item, UUID goldsmith) {
        Response r = change(order, item, "/assign", staff.token(), "goldsmithId", goldsmith == null ? null : goldsmith.toString());
        done(r, 200);
        return r.json();
    }

    private Response get(String path, Member who) {
        return call("GET", path, who.token(), null);
    }

    private static String itemId(JsonNode order, int item) {
        return text(order, "items", String.valueOf(item), "id");
    }

    @Test
    void giving() {
        JsonNode o = give(book(draft(item())), 0, ravi.id());
        assertThat(text(o, "items", "0", "goldsmithId")).isEqualTo(ravi.id().toString());
        assertThat(text(o, "items", "0", "goldsmith")).startsWith("GOLDSMITH");
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action() + " " + text(a.after(), "goldsmithId")).isEqualTo("WORK_GIVEN " + ravi.id());
        assertThat(give(o, 0, ravi.id())).isEqualTo(o);
        JsonNode back = give(o, 0, null);
        assertThat(back.path("items").path(0).path("goldsmithId").isNull()).isTrue();
        refused(change(o, 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 409, "VERSION_CHANGED");
        refused(change(back, 0, "/assign", staff.token()), 400, "FIELD_INVALID");
    }

    @Test
    void refusedPeople() {
        JsonNode o = book(draft(item()));
        Member left = addMember(shop.id(), "GOLDSMITH");
        db.sql("update membership set active = false where id = :id").param("id", left.id()).update();
        for (UUID bad : List.of(left.id(), staff.id(), shop.ownerId())) {
            refused(change(o, 0, "/assign", staff.token(), "goldsmithId", bad.toString()), 400, "FIELD_INVALID");
        }
        UUID stranger = fx.member(fx.shop(), "GOLDSMITH");
        refused(change(o, 0, "/assign", staff.token(), "goldsmithId", stranger.toString()), 404, "NOT_FOUND");
        refused(change(draft(item()), 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 409, "STEP_NOT_ALLOWED");
        ready(o, 0);
        refused(change(read(o), 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 409, "STEP_NOT_ALLOWED");
    }

    /** Staff cannot open the list of users, so they choose from this one. */
    @Test
    void whoCanBeGivenWork() {
        Member left = addMember(shop.id(), "GOLDSMITH");
        db.sql("update membership set active = false where id = :id").param("id", left.id()).update();
        Response r = call("GET", API + "/users/goldsmiths", staff.token(), null);
        done(r, 200);
        assertThat(each(r.json().path("items"), "id")).containsExactly(ravi.id().toString());
        assertThat(r.body()).doesNotContain(ravi.mobile());
    }

    @Test
    void work() {
        JsonNode o = give(book(draft(item("designNotes", "Hook clasp", "promisedOn", today().toString()))), 0, ravi.id());
        JsonNode mine = get(ASSIGNED, ravi).json().path("items").path(0);
        assertThat(text(mine, "orderNumber")).isEqualTo("ORD-1001");
        assertThat(text(mine, "category") + " " + text(mine, "categoryKn") + " " + text(mine, "carat")).isEqualTo("Chain ಸರ 22K");
        assertThat(text(mine, "expectedGross") + " " + text(mine, "expectedStone") + " " + text(mine, "expectedNet"))
                .isEqualTo("10.500 0.500 10.000");
        assertThat(mine.path("actualGross").isNull()).isTrue();
        assertThat(get(ASSIGNED + "/" + itemId(o, 0), ravi).json()).isEqualTo(mine);

        UUID key = UUID.randomUUID();
        String path = path(o) + "/items/" + itemId(o, 0) + "/progress";
        Object body = body(mine.path("version").asInt(), "newStatus", "IN_PROGRESS", "note", "Started");
        Response r = save(path, ravi.token(), key, body);
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("IN_PROGRESS");
        assertThat(text(r.json(), "events", "0", "note")).isEqualTo("Started");
        assertThat(save(path, ravi.token(), key, body).json()).isEqualTo(r.json());

        // Only the shop can fail a check or finish an item.
        Response checked = saveNew(path, ravi.token(), body(r.json().path("version").asInt(), "newStatus", "QUALITY_CHECK"));
        done(checked, 200);
        int version = checked.json().path("version").asInt();
        refused(saveNew(path, ravi.token(), body(version, "newStatus", "IN_PROGRESS", "note", "Again")), 409, "STEP_NOT_ALLOWED");
        refused(saveNew(path, ravi.token(), body(version, "newStatus", "READY")), 409, "STEP_NOT_ALLOWED");
        ready(o, 0);
        assertThat(text(get(ASSIGNED + "/" + itemId(o, 0), ravi).json(), "actualGross")).isEqualTo("10.500");
    }

    /** AC-13 */
    @Test
    void reassigned() {
        Member kiran = addMember(shop.id(), "GOLDSMITH");
        JsonNode o = give(book(draft(item())), 0, ravi.id());
        String one = ASSIGNED + "/" + itemId(o, 0);
        String progress = path(o) + "/items/" + itemId(o, 0) + "/progress";
        UUID key = UUID.randomUUID();
        Object body = body(o.path("items").path(0).path("version").asInt(), "note", "Started");
        done(save(progress, ravi.token(), key, body), 200);
        refused(get(one, kiran), 404, "NOT_FOUND");
        refused(save(progress, kiran.token(), key, body), 404, "NOT_FOUND");

        JsonNode moved = give(read(o), 0, kiran.id());
        assertThat(get(ASSIGNED, ravi).json().path("items")).isEmpty();
        refused(get(one, ravi), 404, "NOT_FOUND");
        refused(save(progress, ravi.token(), key, body), 404, "NOT_FOUND"); // not even the answer from before
        refused(saveNew(progress, ravi.token(), body(moved.path("items").path(0).path("version").asInt(), "note", "Mine")),
                404, "NOT_FOUND");
        done(get(one, kiran), 200);
        done(saveNew(progress, kiran.token(), body(moved.path("items").path(0).path("version").asInt(), "note", "Mine")), 200);
    }

    private static void names(JsonNode node, List<String> into) {
        node.properties().forEach(p -> into.add(p.getKey()));
        node.forEach(child -> names(child, into));
    }

    /** AC-13: no price, reason or detail of the customer, by name or by value. */
    @Test
    void nothingPrivate() {
        db.sql("update customer set name = 'Kavitha Hegde', mobile = '+919876543210', address = 'Vidyanagar' where id = :id")
                .param("id", customer).update();
        Response created = create(shop.owner(), item("makingRate", "457", "reason", "Cousin of ours", "discountType", "AMOUNT",
                "discountValue", "777"), item());
        done(created, 201);
        JsonNode o = give(book(created.json()), 0, ravi.id());
        done(change(o, 0, "/estimates", shop.owner(), "makingRate", "463", "reason", "Promised it"), 200);
        done(change(o, 1, "/cancel", shop.owner(), "reason", "No money left"), 200);

        List<Response> answers = new ArrayList<>(List.of(get(ASSIGNED, ravi), get(ASSIGNED + "/" + itemId(o, 0), ravi)));
        JsonNode mine = answers.getLast().json();
        answers.add(saveNew(path(o) + "/items/" + itemId(o, 0) + "/progress", ravi.token(),
                body(mine.path("version").asInt(), "newStatus", "IN_PROGRESS")));
        for (Response r : answers) {
            done(r, 200);
            assertThat(r.body()).doesNotContain(customer.toString());
            // IDs and times can hold any digits by chance.
            String rest = r.body().replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}|\"at\":\"[^\"]*\"", "");
            assertThat(rest).doesNotContain("Kavitha", "9876543210", "Vidyanagar", "Cousin", "Promised", "No money", "457",
                    "463", "777", "10000", "118862");
            List<String> names = new ArrayList<>();
            names(r.json(), names);
            assertThat(names).contains("orderNumber").noneMatch(n -> NOT_THEIRS.matcher(n).find());
        }
        for (String path : List.of(path(o), ORDERS, API + "/customers/" + customer)) {
            assertThat(get(path, ravi).status()).as(path).isIn(403, 405, 404);
        }
    }

    @Test
    void list() {
        JsonNode o = book(draft(item("description", "None"), item("description", "Later", "promisedOn", today().plusDays(9).toString()),
                item("description", "Soon", "promisedOn", today().plusDays(1).toString()), item("description", "Not his")));
        for (int i = 0; i < 3; i++) {
            o = give(o, i, ravi.id());
        }
        JsonNode cancelled = give(book(draft(item("description", "Cancelled"))), 0, ravi.id());
        done(saveNew(path(cancelled) + "/cancel", staff.token(), body(cancelled.path("version").asInt(), "reason", "No")), 200);

        assertThat(each(get(ASSIGNED, ravi).json().path("items"), "description")).containsExactly("Soon", "Later", "None");
        JsonNode page = get(ASSIGNED + "?limit=2", ravi).json();
        assertThat(each(page.path("items"), "description")).containsExactly("Soon", "Later");
        JsonNode rest = get(ASSIGNED + "?limit=2&cursor=" + text(page, "nextCursor"), ravi).json();
        assertThat(each(rest.path("items"), "description")).containsExactly("None");
        assertThat(rest.path("nextCursor").isNull()).isTrue();

        done(change(o, 1, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        assertThat(each(get(ASSIGNED + "?status=IN_PROGRESS", ravi).json().path("items"), "description")).containsExactly("Later");
        refused(get(ASSIGNED + "?status=BAD", ravi), 400, "FIELD_INVALID");
        refused(get(ASSIGNED + "?cursor=BAD", ravi), 400, "FIELD_INVALID");
    }
}
