package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PreviewTest extends OrderTest {

    @SafeVarargs
    private Response preview(String token, Map<String, Object>... items) {
        return call("POST", API + "/calculations/preview", token, Map.of("items", List.of(items)));
    }

    private static void fieldRefused(Response r, String... names) {
        refused(r, 400, "FIELD_INVALID");
        assertThat(r.json().path("fields").propertyNames()).containsExactlyInAnyOrder(names);
    }

    @Test
    void srsEstimate() {
        Response r = preview(staff.token(), item());
        done(r, 200);
        assertThat(text(r.json(), "total")).isEqualTo("118862.00");
        assertThat(text(r.json(), "roundOff")).isEqualTo("0.00");
        var price = r.json().path("items").path(0);
        assertThat(text(price, "netWeight")).isEqualTo("10.000");
        assertThat(text(price, "wastageWeight")).isEqualTo("0.800");
        assertThat(text(price, "metalValue")).isEqualTo("100000.00");
        assertThat(text(price, "wastageValue")).isEqualTo("8000.00");
        assertThat(text(price, "makingCharge")).isEqualTo("5400.00");
        assertThat(text(price, "subtotal")).isEqualTo("115400.00");
        assertThat(text(price, "cgst")).isEqualTo("1731.00");
        assertThat(text(price, "taxGroups", "0", "rate")).isEqualTo("3.00");
        assertThat(text(price, "total")).isEqualTo("118862.00");
        assertThat(count("job") + count("price_calculation")).isZero();
    }

    /** AC-06 */
    @Test
    void smallRing() {
        db.sql("update category set min_making = 800 where id = :id").param("id", chain).update();
        var price = preview(staff.token(), item("grossWeight", "1.000", "stoneWeight", "0", "stoneValue", "0")).json()
                .path("items").path(0);
        assertThat(text(price, "makingCharge")).isEqualTo("800.00");
        assertThat(price.path("minimumUsed").asBoolean()).isTrue();
    }

    @Test
    void usualCharges() {
        var usual = preview(staff.token(), item()).json().path("items").path(0);
        assertThat(text(usual, "makingRate")).isEqualTo("500.00");
        assertThat(text(usual, "wastageInput")).isEqualTo("8.000");

        // Sending the usual values is not a change.
        done(preview(staff.token(), item("makingRate", "500", "wastageType", "PERCENT", "wastageValue", "8")), 200);
        for (Object[] other : new Object[][] {{"makingRate", "450"}, {"wastageValue", "7"}, {"minMaking", "100"},
                {"wastageType", "GRAMS", "wastageValue", "8"}}) {
            Map<String, Object> changed = item(other);
            refused(preview(staff.token(), changed), 403, "OWNER_ONLY");
            refused(preview(shop.owner(), changed), 422, "REASON_NEEDED");
            changed.put("reason", "Old customer");
            refused(preview(staff.token(), changed), 403, "OWNER_ONLY");
            done(preview(shop.owner(), changed), 200);
        }
        settings("staff_can_change_charges = true");
        refused(preview(staff.token(), item("makingRate", "450")), 422, "REASON_NEEDED");
        refused(preview(staff.token(), item("makingRate", "450", "reason", " ")), 422, "REASON_NEEDED");
        done(preview(staff.token(), item("makingRate", "450", "reason", "Old customer")), 200);
        fieldRefused(preview(shop.owner(), item("wastageType", "GRAMS")), "items[0].wastageValue");
    }

    @Test
    void discountOverItems() {
        settings("staff_discount_limit = 1000");
        Map<String, Object> cheaper = item("discountType", "AMOUNT", "discountValue", "600");
        done(preview(staff.token(), cheaper), 200);
        Response r = preview(staff.token(), cheaper, cheaper);
        refused(r, 403, "DISCOUNT_LIMIT");
        assertThat(text(r.json(), "params", "limit")).isEqualTo("1000.00");
        done(preview(shop.owner(), cheaper, cheaper), 200);
        // A percentage counts as the rupees it takes off: 1% of 115400.
        refused(preview(staff.token(), item("discountType", "PERCENT", "discountValue", "1")), 403, "DISCOUNT_LIMIT");
        refused(preview(shop.owner(), item("discountType", "AMOUNT", "discountValue", "115400.01")), 422, "DISCOUNT_TOO_HIGH");
    }

    @Test
    void stones() {
        Map<String, Object> listed = item();
        listed.remove("stoneValue");
        listed.put("stones", List.of(Map.of("name", "Ruby", "pieces", 12, "weight", "0.4", "value", "1500"),
                Map.of("name", "ವಜ್ರ", "weightUnit", "CARAT", "value", "500")));
        Response r = preview(staff.token(), listed);
        done(r, 200);
        assertThat(text(r.json(), "items", "0", "stoneValue")).isEqualTo("2000.00");
        assertThat(text(r.json(), "items", "0", "stones", "1", "weightUnit")).isEqualTo("CARAT");
        assertThat(text(r.json(), "total")).isEqualTo("118862.00");
        listed.put("stoneValue", "2000");
        fieldRefused(preview(staff.token(), listed), "items[0].stoneValue");
        fieldRefused(preview(staff.token(), item("stoneValue", null, "stones", List.of(Map.of("value", "x")))),
                "items[0].stones[0].name", "items[0].stones[0].value");
    }

    @Test
    void refusedItems() {
        refused(preview(staff.token(), item("grossWeight", "0.500")), 400, "WEIGHT_INVALID");
        fieldRefused(preview(staff.token(), item("grossWeight", "10,5")), "items[0].grossWeight");
        fieldRefused(preview(staff.token(), item(), item("grossWeight", null, "wastageValue", "101", "discountValue", "5")),
                "items[1].grossWeight", "items[1].wastageValue", "items[1].discountType");
        fieldRefused(preview(staff.token(), item("discountType", "PERCENT", "discountValue", "101")), "items[0].discountValue");
        fieldRefused(preview(staff.token(), item("discountType", "AMOUNT")), "items[0].discountValue");
        fieldRefused(preview(staff.token(), item("categoryId", UUID.randomUUID().toString(), "caratId", "x")),
                "items[0].categoryId", "items[0].caratId");
        fieldRefused(preview(staff.token()), "items");
        fieldRefused(call("POST", API + "/calculations/preview", staff.token(), Map.of("items", "x")), "items");
        fieldRefused(call("POST", API + "/calculations/preview", staff.token(), Map.of("items", List.of(1))), "items");
        fieldRefused(call("POST", API + "/calculations/preview", staff.token(),
                Map.of("items", Collections.nCopies(31, item()))), "items");
    }

    /** 30 items with long Kannada notes are more than other calls may send. */
    @Test
    void aBigOrderFits() {
        List<Object> items = new ArrayList<>(Collections.nCopies(30, item("designNotes", "ಕನ್ನಡ ".repeat(300))));
        Response r = call("POST", API + "/calculations/preview", staff.token(), Map.of("items", items));
        done(r, 200);
        assertThat(text(r.json(), "total")).isEqualTo("3565860.00");
        Response huge = call("POST", API + "/calculations/preview", staff.token(), Map.of("items", "x".repeat(300_000)));
        assertThat(huge.status()).isEqualTo(413);
    }

    @Test
    void missingRates() {
        nextMorning();
        rate("24K", "11000");
        Response r = preview(staff.token(), item(), item("caratId", carat("24K").toString()),
                item("caratId", carat("18K").toString()), item());
        refused(r, 409, "RATE_MISSING");
        assertThat(r.json().path("params").path("carats").values()).extracting(n -> n.asString(""))
                .containsExactly("22K", "18K");
        assertThat(text(r.json(), "params", "date")).isEqualTo(today().toString());
    }

    /** FR-PRICE-11 */
    @Test
    void gst() {
        db.sql("delete from tax_rule where tenant_id = :t and component = 'STONE'").param("t", shop.id()).update();
        refused(preview(staff.token(), item()), 409, "GST_RATES_MISSING");
        settings("gstin = null");
        Response r = preview(staff.token(), item());
        assertThat(text(r.json(), "items", "0", "cgst")).isEqualTo("0.00");
        assertThat(text(r.json(), "total")).isEqualTo("115400.00");
    }

    /** The app cannot choose the rate. */
    @Test
    void aRateFromTheAppIsIgnored() {
        assertThat(text(preview(staff.token(), item("rate", "1")).json(), "total")).isEqualTo("118862.00");
    }
}
