package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What staff gave stays within their limit, and what the owner gave never gets in their way (LLD 6.3). */
class DiscountTest extends OrderTest {

    private JsonNode made(Response r, int status) {
        done(r, status);
        return r.json();
    }

    private Response patch(JsonNode order, String token, Object... items) {
        return call("PATCH", path(order), token, body(order.path("version").asInt(), "items", List.of(items)));
    }

    private static String id(JsonNode order, int item) {
        return text(order, "items", String.valueOf(item), "id");
    }

    private Response estimate(JsonNode order, int item, Object... fields) {
        return change(order, item, "/estimates", staff.token(), fields);
    }

    /** The owner's larger discount must not hide a staff discount that grows with the weight. */
    @Test
    void staffDiscountBehindTheOwners() {
        settings("staff_discount_limit = 1000");
        JsonNode o = draft(item("grossWeight", "1.5", "discountType", "PERCENT", "discountValue", "5")); // 667.00
        o = made(patch(o, shop.owner(), Map.of("id", id(o, 0)), item("discountType", "AMOUNT", "discountValue", "2000")), 200);
        refused(patch(o, staff.token(), Map.of("id", id(o, 0), "grossWeight", "100"), Map.of("id", id(o, 1))), 403, "DISCOUNT_LIMIT");
        refused(patch(o, staff.token(), Map.of("id", id(o, 0), "grossWeight", "100")), 403, "DISCOUNT_LIMIT");
        o = book(o);
        refused(estimate(o, 0, "grossWeight", "100"), 403, "DISCOUNT_LIMIT");
        o = made(estimate(o, 0, "grossWeight", "1.6"), 200); // still within the limit
        o = made(change(o, 0, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        o = made(change(o, 0, "/progress", staff.token(), "newStatus", "QUALITY_CHECK"), 200);
        refused(change(o, 0, "/complete", staff.token(), "grossWeight", "100"), 403, "DISCOUNT_LIMIT");
    }

    /** The owner's own percentage may grow past the staff limit when the rate or the weight does. */
    @Test
    void ownersDiscountJustUnderTheLimit() {
        settings("staff_discount_limit = 11600");
        JsonNode o = made(create(shop.owner(), item("discountType", "PERCENT", "discountValue", "10")), 201); // 11540.00
        rate("22K", "10300");
        Response changed = confirm(o, text(o, "balance", "billTotal"));
        refused(changed, 409, "TOTAL_CHANGED");
        o = made(confirm(o, text(changed.json(), "params", "total")), 200);
        assertThat(text(o, "items", "0", "price", "discount")).isEqualTo("11864.00");
        o = made(change(o, 0, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        o = made(change(o, 0, "/progress", staff.token(), "newStatus", "QUALITY_CHECK"), 200);
        done(change(o, 0, "/complete", staff.token(), "grossWeight", "10.900"), 200);
    }

    @Test
    void staffMayLowerButNotRaise() {
        settings("staff_discount_limit = 1000");
        JsonNode o = book(made(create(shop.owner(), item("discountType", "AMOUNT", "discountValue", "5000"),
                item("discountType", "AMOUNT", "discountValue", "500")), 201));
        o = made(estimate(o, 1, "discountType", null), 200);
        o = made(estimate(o, 0, "discountValue", "4000"), 200);
        refused(estimate(o, 0, "discountValue", "4500"), 403, "DISCOUNT_LIMIT");
        refused(estimate(o, 1, "discountType", "AMOUNT", "discountValue", "100"), 403, "DISCOUNT_LIMIT");
        // Still the owner's, only smaller, so it does not stop other changes.
        done(estimate(o, 0, "grossWeight", "11"), 200);
    }

    /** A staff discount does not become the owner's because the owner saves something else. */
    @Test
    void ownerChangesOnlyTheWeight() {
        settings("staff_discount_limit = 1000");
        JsonNode o = book(draft(item("grossWeight", "1.5", "discountType", "PERCENT", "discountValue", "5")));
        o = made(change(o, 0, "/estimates", shop.owner(), "grossWeight", "20"), 200);
        refused(estimate(o, 0, "grossWeight", "21"), 403, "DISCOUNT_LIMIT");
        done(estimate(o, 0, "grossWeight", "19"), 200); // less than the owner accepted
    }
}
