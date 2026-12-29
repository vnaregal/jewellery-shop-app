package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CompleteTest extends OrderTest {

    /** Booked, and waiting for its quality check. */
    @SafeVarargs
    private JsonNode toCheck(Map<String, Object>... items) {
        Response made = create(shop.owner(), items);
        done(made, 201);
        JsonNode o = book(made.json());
        for (int i = 0; i < items.length; i++) {
            o = change(o, i, "/progress", staff.token(), "newStatus", "IN_PROGRESS").json();
            o = change(o, i, "/progress", staff.token(), "newStatus", "QUALITY_CHECK").json();
        }
        return o;
    }

    private Response complete(JsonNode order, int item, Object... fields) {
        return change(order, item, "/complete", staff.token(), fields);
    }

    /** AC-03 and AC-05: the finished chain weighs more, and is charged at the rate of the booking day. */
    @Test
    void srsFinalBill() {
        JsonNode o = toCheck(item(), item("description", "Second"));
        nextMorning();
        rate("22K", "10300");
        Response r = complete(o, 0, "grossWeight", "10.900", "huid", "ab12cd");
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("IN_PROGRESS");
        assertThat(text(r.json(), "balance", "billTotal")).isEqualTo("242396.00");
        done(change(r.json(), 1, "/cancel", staff.token(), "reason", "Not wanted"), 200);

        JsonNode last = read(o);
        JsonNode i = last.path("items").path(0);
        assertThat(text(last, "status")).isEqualTo("READY");
        assertThat(text(last, "balance", "billTotal")).isEqualTo("123534.00");
        assertThat(text(i, "status") + " " + text(i, "huid")).isEqualTo("READY AB12CD");
        assertThat(text(i, "finalPrice", "subtotal")).isEqualTo("119936.00");
        assertThat(text(i, "finalPrice", "cgst")).isEqualTo("1799.04");
        assertThat(text(i, "finalPrice", "rate")).isEqualTo("10000.00");
        assertThat(text(i, "price", "total")).isEqualTo("118862.00"); // the estimate stays
        assertThat(i.path("estimates").size()).isEqualTo(1);
        assertThat(audit(shop.id())).extracting(Audited::action).contains("ITEM_COMPLETED");
    }

    @Test
    void correct() {
        JsonNode o = complete(toCheck(item()), 0, "grossWeight", "10.900", "stoneWeight", "0.400").json();
        Response r = complete(o, 0, "grossWeight", "10.800");
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "finalPrice", "grossWeight")).isEqualTo("10.800");
        assertThat(text(r.json(), "items", "0", "finalPrice", "stoneWeight")).isEqualTo("0.400"); // as entered before
        assertThat(db.sql("select count(*) from price_calculation where tenant_id = :t and purpose = 'FINAL'")
                .param("t", shop.id()).query(Integer.class).single()).isEqualTo(2);
        assertThat(complete(r.json(), 0, "grossWeight", "10.800").json()).isEqualTo(r.json());
        assertThat(text(complete(r.json(), 0, "grossWeight", "10.800", "huid", "ZZ9999").json(), "items", "0", "huid"))
                .isEqualTo("ZZ9999");
    }

    /** Staff enter a heavier ornament. The owner's 10% is more rupees now, and that is fine. */
    @Test
    void ownersDiscount() {
        settings("staff_discount_limit = 1000");
        JsonNode o = book(created(item("discountType", "PERCENT", "discountValue", "10")));
        o = checked(o);
        Response r = complete(o, 0, "grossWeight", "10.900");
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "finalPrice", "discount")).isEqualTo("11993.60");
        refused(complete(r.json(), 0, "grossWeight", "10.900", "discountValue", "11"), 403, "DISCOUNT_LIMIT");
    }

    @Test
    void staffDiscount() {
        settings("staff_discount_limit = 1160");
        JsonNode o = checked(book(draft(item("discountType", "PERCENT", "discountValue", "1")))); // 1154.00
        refused(complete(o, 0, "grossWeight", "10.900"), 403, "DISCOUNT_LIMIT"); // 1199.36
        done(change(o, 0, "/complete", shop.owner(), "grossWeight", "10.900"), 200);
    }

    private JsonNode created(Map<String, Object> item) {
        Response r = create(shop.owner(), item);
        done(r, 201);
        return r.json();
    }

    private JsonNode checked(JsonNode o) {
        JsonNode started = change(o, 0, "/progress", staff.token(), "newStatus", "IN_PROGRESS").json();
        return change(started, 0, "/progress", staff.token(), "newStatus", "QUALITY_CHECK").json();
    }

    /** What was promised is still made, also when the shop has stopped offering it. */
    @Test
    void switchedOff() {
        JsonNode o = toCheck(item());
        db.sql("update carat set active = false where tenant_id = :t").param("t", shop.id()).update();
        db.sql("update category set active = false, making_rate = 900 where tenant_id = :t").param("t", shop.id()).update();
        Response r = complete(o, 0, "grossWeight", "10.900");
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "finalPrice", "makingRate")).isEqualTo("500.00");
    }

    @Test
    void tooEarly() {
        JsonNode draft = draft(item());
        refused(complete(draft, 0, "grossWeight", "10.900"), 409, "STEP_NOT_ALLOWED");
        JsonNode o = book(draft);
        refused(complete(o, 0, "grossWeight", "10.900"), 409, "STEP_NOT_ALLOWED");
        o = change(o, 0, "/progress", staff.token(), "newStatus", "IN_PROGRESS").json();
        refused(complete(o, 0, "grossWeight", "10.900"), 409, "STEP_NOT_ALLOWED");
        o = change(o, 0, "/progress", staff.token(), "newStatus", "QUALITY_CHECK").json();
        refused(complete(o, 0, "stoneWeight", "0.500"), 400, "FIELD_INVALID");
        refused(complete(o, 0, "grossWeight", "0.500"), 400, "WEIGHT_INVALID");
        refused(complete(o, 0, "grossWeight", "10.900", "makingRate", "400", "reason", "x"), 403, "OWNER_ONLY");
    }

    /** Only the gold rate is locked. */
    @Test
    void gstOfTheDay() {
        JsonNode o = toCheck(item());
        nextMorning();
        for (String part : java.util.List.of("METAL", "MAKING", "STONE", "HALLMARK", "OTHER")) {
            gst(part, "5", today());
        }
        assertThat(text(complete(o, 0, "grossWeight", "10.500").json(), "items", "0", "finalPrice", "cgst")).isEqualTo("2885.00");
    }
}
