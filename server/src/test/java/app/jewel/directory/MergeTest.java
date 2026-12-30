package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MergeTest extends DirectoryTest {

    private static final String MOBILE = "9812345670";
    private static final String OTHER_MOBILE = "9812345671";

    /** Each detail alone: an empty one is taken from the duplicate, a filled one stays. */
    @Test
    void fillsOnlyWhatIsEmpty() {
        Map<String, List<String>> details = Map.of(
                "mobile", List.of("+91" + MOBILE, "+91" + OTHER_MOBILE),
                "deliveryAddress", List.of("Shop 4, Hubballi", "Shop 9, Gadag"),
                "email", List.of("asha@example.com", "a.hegde@example.com"),
                "pan", List.of("QWXYZ1234K", "QWXYZ1234L"),
                "gstin", List.of("29ABCDE1234F1ZW", "29AAGCB7383J1Z4"));
        details.forEach((name, values) -> {
            JsonNode kept = customer("Asha", null);
            JsonNode now = merged(kept, customer("Asha H", null, name, values.get(0)));
            assertThat(text(now, name)).as(name).isEqualTo(values.get(0));
            assertThat(text(now, "name")).isEqualTo("Asha");
            now = merged(kept, customer("Asha H", null, name, values.get(1)));
            assertThat(text(now, name)).as(name).isEqualTo(values.get(0));
        });
    }

    @Test
    void addressAndStateBelongTogether() {
        JsonNode elsewhere = merged(customer("Asha", null, "stateCode", "27"),
                customer("Asha H", null, "address", "Gokul Road", "stateCode", "29"));
        assertThat(text(elsewhere, "address")).isEqualTo("Gokul Road");
        assertThat(text(elsewhere, "stateCode")).isEqualTo("29");

        JsonNode stays = merged(customer("Asha", null, "address", "FC Road, Pune"),
                customer("Asha H", null, "address", "Gokul Road", "stateCode", "29"));
        assertThat(text(stays, "address")).isEqualTo("FC Road, Pune");
        assertThat(text(stays, "stateCode")).isNull();

        JsonNode nothingToTake = merged(customer("Asha", null, "stateCode", "27"), customer("Asha H", null));
        assertThat(text(nothingToTake, "stateCode")).isEqualTo("27");
    }

    /** Consent was given for a number. */
    @Test
    void consent() {
        JsonNode agreed = customer("Asha H", MOBILE, "messageConsent", true);
        String at = text(agreed, "messageConsentAt");
        later(Duration.ofMinutes(5));

        JsonNode numberMoves = merged(customer("Asha", null), agreed);
        assertThat(text(numberMoves, "messageConsentAt")).isEqualTo(at);

        JsonNode sameNumber = merged(customer("Asha", MOBILE), numberMoves);
        assertThat(text(sameNumber, "messageConsentAt")).isEqualTo(at);

        JsonNode otherNumber = merged(customer("Asha", OTHER_MOBILE), sameNumber);
        assertThat(otherNumber.path("messageConsent").asBoolean(true)).isFalse();

        JsonNode both = customer("Asha", OTHER_MOBILE, "messageConsent", true);
        later(Duration.ofMinutes(5));
        JsonNode ownDate = merged(both, customer("Asha H", OTHER_MOBILE, "messageConsent", true));
        assertThat(text(ownDate, "messageConsentAt")).isEqualTo(text(both, "messageConsentAt")).isNotEqualTo(at);
    }

    /** A number that comes without consent does not get one that was given for no number. */
    @Test
    void consentWithoutANumber() {
        JsonNode now = merged(customer("Asha", null, "messageConsent", true), customer("Asha H", MOBILE));
        assertThat(text(now, "mobile")).isEqualTo("+91" + MOBILE);
        assertThat(now.path("messageConsent").asBoolean(true)).isFalse();
    }

    @Test
    void everythingMoves() {
        JsonNode kept = customer("Asha", MOBILE, "address", "Gokul Road");
        JsonNode duplicate = customer("Asha H", OTHER_MOBILE, "address", "Station Road");
        JsonNode own = orderFor(kept);
        JsonNode estimate = orderFor(duplicate);
        JsonNode open = book(orderFor(duplicate));
        paid(open, "UPI", "5000");
        JsonNode sold = finish(book(orderFor(duplicate)));
        JsonNode bill = billed(sold, "123534.00");
        paid(sold, "UPI", "100000");
        List<JsonNode> orders = List.of(own, estimate, open, sold);
        List<JsonNode> before = orders.stream().map(this::read).toList();
        JsonNode billBefore = printed(text(bill, "id"));

        merged(kept, duplicate);

        for (int i = 0; i < orders.size(); i++) {
            JsonNode now = read(orders.get(i));
            assertThat(text(now, "customerId")).isEqualTo(text(kept, "id"));
            assertThat(text(now, "customerName")).isEqualTo("Asha");
            assertThat(now.path("balance")).isEqualTo(before.get(i).path("balance"));
            assertThat(now.path("version").asInt()).isEqualTo(before.get(i).path("version").asInt() + (i == 0 ? 0 : 1));
        }
        assertThat(printed(text(bill, "id"))).isEqualTo(billBefore);
        assertThat(audit(shop.id())).filteredOn(a -> a.action().equals("CUSTOMERS_MERGED")).singleElement().satisfies(a -> {
            assertThat(a.entity()).isEqualTo("customer");
            assertThat(a.entityId()).hasToString(text(kept, "id"));
            assertThat(a.byMember()).isEqualTo(shop.ownerId());
            assertThat(a.before()).isEmpty();
            assertThat(a.after().propertyNames()).containsExactlyInAnyOrder("duplicateId", "jobsMoved"); // never a detail
            assertThat(text(a.after(), "duplicateId")).isEqualTo(text(duplicate, "id"));
            // Without them nobody could undo a wrong merge by hand.
            assertThat(a.after().path("jobsMoved").valueStream().map(j -> j.asString("")))
                    .containsExactlyInAnyOrder(text(estimate, "id"), text(open, "id"), text(sold, "id"));
        });
    }

    /** What was taken before stays. The next cash payment counts both. */
    @Test
    void cashOfBoth() {
        settings("pan_limit = 9000000");
        JsonNode kept = customer("Asha", MOBILE);
        JsonNode duplicate = customer("Asha H", MOBILE);
        JsonNode one = book(orderFor(kept, "grossWeight", "50"));
        JsonNode two = book(orderFor(duplicate, "grossWeight", "50"));
        paid(one, "CASH", "150000");
        paid(two, "CASH", "150000");
        merged(kept, duplicate);
        Response r = pay(one, "CASH", "1");
        refused(r, 422, "CASH_LIMIT");
        assertThat(text(r.json(), "params", "total")).isEqualTo("300001.00");
    }

    /** Any old record leads to the right one in one step. */
    @Test
    void chain() {
        JsonNode a = customer("Asha A", null);
        JsonNode b = customer("Asha B", null);
        JsonNode c = customer("Asha C", null);
        merged(a, b);
        merged(c, a);
        for (JsonNode old : List.of(a, b)) {
            JsonNode now = person(old);
            assertThat(text(now, "mergedIntoId")).isEqualTo(text(c, "id"));
            assertThat(now.path("hidden").asBoolean(true)).isFalse();
            refused(merge(now, person(c)), 409, "CUSTOMER_CLOSED");
            refused(merge(person(c), now), 409, "CUSTOMER_CLOSED");
            refused(call("PATCH", CUSTOMERS + "/" + text(old, "id"), staff.token(),
                    body(now.path("version").asInt(), "name", "Usha")), 409, "CUSTOMER_CLOSED");
            Response order = saveNew(ORDERS, staff.token(), fields("customerId", text(old, "id"), "items", List.of(item())));
            refused(order, 400, "FIELD_INVALID");
            assertThat(order.json().path("fields").has("customerId")).isTrue();
        }
        assertThat(text(person(c), "mergedIntoId")).isNull();
        JsonNode list = call("GET", CUSTOMERS + "?text=Asha", staff.token(), null).json().path("items");
        assertThat(each(list, "id")).containsExactly(text(c, "id"));
    }

    @Test
    void openScreens() {
        JsonNode kept = customer("Asha", MOBILE);
        JsonNode duplicate = customer("Asha H", OTHER_MOBILE);
        JsonNode open = orderFor(duplicate);
        done(merge(kept, duplicate), 200);
        refused(call("PATCH", path(open), staff.token(), body(open.path("version").asInt(), "customerId", text(duplicate, "id"))),
                409, "VERSION_CHANGED");
        assertThat(text(read(open), "customerId")).isEqualTo(text(kept, "id"));

        JsonNode another = customer("Asha K", null);
        refused(merge(kept, another), 409, "VERSION_CHANGED");
        done(call("PATCH", CUSTOMERS + "/" + text(another, "id"), staff.token(), body(0, "name", "Asha Kulkarni")), 200);
        refused(merge(person(kept), another), 409, "VERSION_CHANGED");
        assertThat(text(person(another), "mergedIntoId")).isNull();
    }

    @Test
    void notMerged() {
        JsonNode kept = customer("Asha", MOBILE);
        JsonNode before = person(kept);
        JsonNode duplicate = customer("Asha H", OTHER_MOBILE);
        String call = CUSTOMERS + "/" + text(kept, "id") + "/merge";
        refused(saveNew(call, staff.token(), merging(kept, duplicate)), 403, "NOT_ALLOWED");
        Response itself = merge(kept, kept);
        refused(itself, 400, "FIELD_INVALID");
        assertThat(itself.json().path("fields").has("duplicateId")).isTrue();
        Response empty = saveNew(call, shop.owner(), Map.of());
        refused(empty, 400, "FIELD_INVALID");
        assertThat(empty.json().path("fields").propertyNames())
                .containsExactlyInAnyOrder("version", "duplicateId", "duplicateVersion");
        refused(saveNew(call, shop.owner(), body(0, "duplicateId", UUID.randomUUID().toString(), "duplicateVersion", 0)),
                404, "NOT_FOUND");

        JsonNode hidden = customer("Asha X", null);
        db.sql("update customer set hidden_at = now(), name = 'Hidden customer' where id = cast(:id as uuid)")
                .param("id", text(hidden, "id")).update();
        refused(merge(kept, hidden), 409, "CUSTOMER_CLOSED");
        refused(merge(hidden, kept), 409, "CUSTOMER_CLOSED");
        refused(call("PATCH", CUSTOMERS + "/" + text(hidden, "id"), staff.token(), body(0, "name", "Usha")), 409, "CUSTOMER_CLOSED");
        assertThat(person(kept)).isEqualTo(before);
        assertThat(audit(shop.id())).noneMatch(a -> a.action().equals("CUSTOMERS_MERGED"));
    }

    @Test
    void sentTwice() {
        JsonNode kept = customer("Asha", MOBILE);
        JsonNode duplicate = customer("Asha H", OTHER_MOBILE);
        UUID key = UUID.randomUUID();
        String call = CUSTOMERS + "/" + text(kept, "id") + "/merge";
        Response first = save(call, shop.owner(), key, merging(kept, duplicate));
        done(first, 200);
        Response second = save(call, shop.owner(), key, merging(kept, duplicate));
        done(second, 200);
        assertThat(second.json()).isEqualTo(first.json());
        assertThat(audit(shop.id())).filteredOn(a -> a.action().equals("CUSTOMERS_MERGED")).hasSize(1);
        assertThat(person(kept).path("version").asInt()).isEqualTo(1);
    }
}
