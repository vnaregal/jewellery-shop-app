package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SettingsTest extends HttpTest {

    private static final String SETTINGS = "/api/v1/settings";
    private static final String GSTIN = "29AABCT1332L1ZA";

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private JsonNode read() {
        Response r = call("GET", SETTINGS, shop.owner(), null);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json();
    }

    /** Sends the change with the version the shop has now. {@code fields} are name and value in turn. */
    private Response change(Object... fields) {
        return call("PATCH", SETTINGS, shop.owner(), body(read().path("version").asInt(), fields));
    }

    private JsonNode changed(Object... fields) {
        Response r = change(fields);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json();
    }

    private static List<String> list(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.isObject() ? n.path("code").asString("") : n.asString("")));
        return out;
    }

    @Test
    void readAndChange() {
        JsonNode before = read();
        Response r = change("phone", "0836 555 0100", "billTerms", List.of("One", "Two"));
        JsonNode after = r.json();
        assertThat(after.path("phone").asString("")).isEqualTo("0836 555 0100");
        assertThat(list(after.path("billTerms"))).containsExactly("One", "Two");
        assertThat(after.path("legalName")).isEqualTo(before.path("legalName"));
        assertThat(after.path("staffDiscountLimit").asString("")).isEqualTo("0.00");
        assertThat(after.path("version").asInt()).isEqualTo(before.path("version").asInt() + 1);
        assertThat(audit(shop.id())).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("SETTINGS_CHANGED");
            assertThat(a.byMember()).isEqualTo(shop.ownerId());
            assertThat(a.requestId()).isEqualTo(r.header("X-Request-Id"));
            assertThat(a.after().propertyNames()).containsExactlyInAnyOrder("phone", "billTerms");
            assertThat(a.before().propertyNames()).containsExactlyInAnyOrder("phone", "billTerms");
        });
    }

    @Test
    void nothingChanged() {
        JsonNode before = read();
        assertThat(changed().path("version")).isEqualTo(before.path("version"));
        assertThat(changed("legalName", before.path("legalName").asString("")).path("version"))
                .isEqualTo(before.path("version"));
        assertThat(audit(shop.id())).isEmpty();
    }

    @Test
    void oldVersion() {
        changed("dueDays", 3);
        refused(call("PATCH", SETTINGS, shop.owner(), body(0, "dueDays", 5)), 409, "VERSION_CHANGED");
        assertThat(read().path("dueDays").asInt()).isEqualTo(3);
        Response none = call("PATCH", SETTINGS, shop.owner(), Map.of("dueDays", 5));
        assertThat(none.json().path("fields").path("version").asString("")).isEqualTo("REQUIRED");
    }

    @Test
    void twoAtOnce() {
        Map<String, Object> change = body(0, "dueDays", 7);
        List<Integer> answers = atOnce(2, () -> call("PATCH", SETTINGS, shop.owner(), change).status());
        assertThat(answers).containsExactlyInAnyOrder(200, 409);
        assertThat(audit(shop.id())).hasSize(1);
    }

    @Test
    void gstin() {
        JsonNode good = changed("gstin", " " + GSTIN.toLowerCase() + " ");
        assertThat(good.path("gstin").asString("")).isEqualTo(GSTIN);
        assertThat(good.path("pan").asString("")).isEqualTo("AABCT1332L");
        assertThat(good.path("warnings")).isEmpty();
        refused(change("gstin", "29AABCT1332L1XT"), 400, "GSTIN_FORMAT");
        assertThat(list(changed("gstin", "29AABCT1332L1ZT").path("warnings"))).containsExactly("GSTIN_CHECK");
        assertThat(list(changed("gstin", "27AAPFU0939F1ZV").path("warnings"))).containsExactly("GSTIN_CHECK");
        assertThat(changed("stateCode", "27").path("warnings")).isEmpty();
        assertThat(changed("gstin", null).path("gstin").isNull()).isTrue();
    }

    @Test
    void panFollowsTheGstin() {
        changed("gstin", GSTIN);
        assertThat(changed("gstin", "27AAPFU0939F1ZV").path("pan").asString("")).isEqualTo("AAPFU0939F");
        assertThat(changed("gstin", null).path("pan").isNull()).isTrue();
        assertThat(changed("pan", "zzzpz9999z").path("pan").asString("")).isEqualTo("ZZZPZ9999Z");
        assertThat(changed("gstin", GSTIN).path("pan").asString("")).isEqualTo("ZZZPZ9999Z");
        JsonNode cleared = changed("gstin", null, "pan", null);
        assertThat(cleared.path("pan").isNull()).isTrue();
        assertThat(cleared.path("gstin").isNull()).isTrue();
    }

    /** An app may send every field of the form, also those that nobody touched. */
    @Test
    void untouchedPanFollowsANewGstin() {
        changed("gstin", GSTIN);
        assertThat(changed("gstin", "27AAPFU0939F1ZV", "pan", "AABCT1332L").path("pan").asString("")).isEqualTo("AAPFU0939F");
        assertThat(changed("gstin", null, "pan", "AAPFU0939F").path("pan").asString("")).isEqualTo("AAPFU0939F");
        assertThat(changed("gstin", GSTIN, "pan", "ZZZPZ9999Z").path("pan").asString("")).isEqualTo("ZZZPZ9999Z");
    }

    @Test
    void refusedValues() {
        Map<String, Object> bad = new HashMap<>();
        bad.put("billPrefix", "ABCD");
        bad.put("billTerms", List.of("1", "2", "3", "4", "5", "6"));
        bad.put("stateCode", "39");
        bad.put("cashLimitAction", "MAYBE");
        bad.put("lateSaleDays", 2);
        bad.put("pan", "ABCDE1234");
        bad.put("legalName", null);
        bad.put("cashLimit", "2,00,000");
        bad.put("dueDays", -1);
        bad.put("repairSac", "99872");
        bad.put("phone", "call me");
        bad.forEach((field, value) -> {
            Response r = change(field, value);
            refused(r, 400, "FIELD_INVALID");
            assertThat(r.json().path("fields").propertyNames()).as(field).containsExactly(field);
        });
        refused(change("billPrefix", "A-"), 400, "FIELD_INVALID");
        assertThat(changed("billPrefix", "slj").path("billPrefix").asString("")).isEqualTo("SLJ");
    }

    @Test
    void auditHidesPan() {
        changed("gstin", GSTIN);
        changed("pan", "ZZZPZ9999Z");
        List<Audited> rows = audit(shop.id());
        assertThat(rows).hasSize(2);
        assertThat(rows.toString()).doesNotContain("AABCT1332L", "ZZZPZ9999Z").contains("29…1ZA");
    }

    @Test
    void whatIsStillMissing() {
        assertThat(list(read().path("setupMissing"))).containsExactly("MAKING_CHARGES");
        changed("gstin", GSTIN);
        assertThat(list(read().path("setupMissing"))).containsExactly("GST_RATES", "MAKING_CHARGES", "REPAIR_SAC");
        db.sql("update category set hsn = null, min_making = 500 where tenant_id = :t").param("t", shop.id()).update();
        changed("repairSac", "998722");
        assertThat(list(read().path("setupMissing"))).containsExactly("GST_RATES", "HSN");
        db.sql("update category set active = false where tenant_id = :t").param("t", shop.id()).update();
        assertThat(list(read().path("setupMissing"))).containsExactly("GST_RATES");
    }

    @Test
    void onlyTheOwner() {
        for (String role : List.of("STAFF", "GOLDSMITH")) {
            String token = addMember(shop.id(), role).token();
            refused(call("GET", SETTINGS, token, null), 403, "NOT_ALLOWED");
            refused(call("PATCH", SETTINGS, token, body(0, "dueDays", 1)), 403, "NOT_ALLOWED");
        }
    }
}
