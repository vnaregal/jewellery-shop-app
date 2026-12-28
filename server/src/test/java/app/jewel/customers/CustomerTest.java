package app.jewel.customers;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CustomerTest extends HttpTest {

    private static final String CUSTOMERS = "/api/v1/customers";

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private Response add(Object... fields) {
        return save(CUSTOMERS, shop.owner(), UUID.randomUUID(), fields(fields));
    }

    private JsonNode added(Object... fields) {
        Response r = add(fields);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json();
    }

    private Response change(JsonNode customer, Object... fields) {
        return call("PATCH", path(customer), shop.owner(), body(customer.path("version").asInt(), fields));
    }

    private static String path(JsonNode customer) {
        return CUSTOMERS + "/" + customer.path("id").asString("");
    }

    private List<String> found(String text) {
        Response r = call("GET", CUSTOMERS + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8), shop.owner(), null);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json().path("items").findValuesAsString("name");
    }

    @Test
    void onlyNameNeeded() {
        JsonNode c = added("name", "ಕವಿತಾ ಹೆಗ್ಡೆ");
        assertThat(c.path("name").asString("")).isEqualTo("ಕವಿತಾ ಹೆಗ್ಡೆ");
        assertThat(c.path("mobile").isNull()).isTrue();
        assertThat(c.path("messageConsent").asBoolean()).isFalse();
        Response none = add();
        refused(none, 400, "FIELD_INVALID");
        assertThat(none.json().path("fields").path("name").asString("")).isEqualTo("REQUIRED");
        String staff = addMember(shop.id(), "STAFF").token();
        assertThat(save(CUSTOMERS, staff, UUID.randomUUID(), fields("name", "By staff")).status()).isEqualTo(201);
    }

    @Test
    void changeKeepsTheRest() {
        JsonNode c = added("name", "Kavitha", "mobile", "9876543210", "address", "Vidyanagar\nHubballi", "email", "k@example.com",
                "deliveryAddress", "Keshwapur", "stateCode", "29");
        JsonNode next = change(c, "address", "Gokul Road", "email", null).json();
        assertThat(next.path("address").asString("")).isEqualTo("Gokul Road");
        assertThat(next.path("email").isNull()).isTrue();
        assertThat(next.path("mobile").asString("")).isEqualTo("+919876543210");
        assertThat(next.path("deliveryAddress").asString("")).isEqualTo("Keshwapur");
        assertThat(next.path("version").asInt()).isEqualTo(1);
        refused(change(c, "address", "X"), 409, "VERSION_CHANGED");
        assertThat(change(next).json().path("version").asInt()).isEqualTo(1);
        assertThat(call("GET", path(c), shop.owner(), null).json().path("address").asString("")).isEqualTo("Gokul Road");
        refused(call("GET", CUSTOMERS + "/" + UUID.randomUUID(), shop.owner(), null), 404, "NOT_FOUND");
    }

    @Test
    void sameKeyTwice() {
        UUID key = UUID.randomUUID();
        var body = fields("name", "ಕವಿತಾ", "mobile", "9876543210");
        Response first = save(CUSTOMERS, shop.owner(), key, body);
        Response again = save(CUSTOMERS, shop.owner(), key, body);
        assertThat(again.status()).isEqualTo(201);
        assertThat(again.json()).isEqualTo(first.json());
        refused(save(CUSTOMERS, shop.owner(), key, fields("name", "Other")), 409, "KEY_REUSED");
        Response none = call("POST", CUSTOMERS, shop.owner(), body);
        assertThat(none.json().path("fields").has("Idempotency-Key")).isTrue();
        UUID together = UUID.randomUUID();
        List<String> ids = atOnce(4, () -> save(CUSTOMERS, shop.owner(), together, fields("name", "Manjunath"))
                .json().path("id").asString(""));
        assertThat(ids).hasSize(4).containsOnly(ids.getFirst());
        assertThat(found("Manjunath")).hasSize(1);
    }

    @Test
    void repeatedMobile() {
        JsonNode first = added("name", "Kavitha", "mobile", "9876543210");
        assertThat(first.path("warnings")).isEmpty();
        JsonNode warning = added("name", "Kavita H", "mobile", "+91 98765 43210").path("warnings").path(0);
        assertThat(warning.path("code").asString("")).isEqualTo("MOBILE_EXISTS");
        assertThat(warning.path("matches").path(0).path("id")).isEqualTo(first.path("id"));
        assertThat(warning.path("matches").path(0).path("name").asString("")).isEqualTo("Kavitha");
        for (int i = 0; i < 5; i++) {
            added("name", "Again " + i, "mobile", "9876543210");
        }
        JsonNode last = added("name", "Eighth", "mobile", "9876543210");
        assertThat(last.path("warnings").path(0).path("matches")).hasSize(5);
        assertThat(change(last, "address", "Dharwad").json().path("warnings")).isEmpty();
        JsonNode other = added("name", "Shobha", "mobile", "9876500000");
        assertThat(change(other, "mobile", "9876543210").json().path("warnings")).hasSize(1);
        shop = newShop();
        assertThat(added("name", "Elsewhere", "mobile", "9876543210").path("warnings")).isEmpty();
    }

    @Test
    void consent() {
        JsonNode c = added("name", "Kavitha", "messageConsent", true);
        String given = c.path("messageConsentAt").asString("");
        assertThat(given).isEqualTo(clock.instant().toString());
        clock.advance(Duration.ofMinutes(5));
        JsonNode same = change(c, "messageConsent", true, "address", "X").json();
        assertThat(same.path("messageConsentAt").asString("")).isEqualTo(given);
        JsonNode gone = change(same, "messageConsent", false).json();
        assertThat(gone.path("messageConsent").asBoolean()).isFalse();
        assertThat(gone.path("messageConsentAt").isNull()).isTrue();
    }

    @Test
    void gstinAndPan() {
        refused(add("name", "Gift House", "gstin", "29AABCT1332L1XT"), 400, "GSTIN_FORMAT");
        refused(add("name", "Gift House", "pan", "ABCDE1234"), 400, "FIELD_INVALID");
        JsonNode good = added("name", "Gift House", "gstin", "29aabct1332l1za", "pan", "aabct1332l");
        assertThat(good.path("gstin").asString("")).isEqualTo("29AABCT1332L1ZA");
        assertThat(good.path("pan").asString("")).isEqualTo("AABCT1332L");
        assertThat(good.path("warnings")).isEmpty();
        assertThat(added("name", "Mumbai Co", "gstin", "27AAPFU0939F1ZV").path("warnings").path(0).path("code")
                .asString("")).isEqualTo("GSTIN_CHECK");
        assertThat(added("name", "Mumbai Co", "gstin", "27AAPFU0939F1ZV", "stateCode", "27").path("warnings")).isEmpty();
    }

    @Test
    void search() {
        added("name", "Kavitha Hegde", "mobile", "9876543210");
        added("name", "ಕವಿತಾ", "mobile", "9812345678");
        added("name", "Bellad 100% Gift_House");
        assertThat(found("98765")).containsExactly("Kavitha Hegde");
        assertThat(found("98765 43210")).containsExactly("Kavitha Hegde");
        assertThat(found("098765-43210")).containsExactly("Kavitha Hegde");
        assertThat(found("+91 9876543210")).containsExactly("Kavitha Hegde");
        assertThat(found("43210")).containsExactly("Kavitha Hegde");
        assertThat(found("91")).as("not the country code").isEmpty();
        assertThat(found("kav")).containsExactly("Kavitha Hegde");
        assertThat(found("HEGDE")).containsExactly("Kavitha Hegde");
        assertThat(found("ಕವಿ")).containsExactly("ಕವಿತಾ");
        assertThat(found("%")).containsExactly("Bellad 100% Gift_House");
        assertThat(found("_")).containsExactly("Bellad 100% Gift_House");
        assertThat(found("\\")).isEmpty();
        assertThat(found(" ")).hasSize(3);
        refused(call("GET", CUSTOMERS + "?text=%00", shop.owner(), null), 400, "FIELD_INVALID");
    }

    @Test
    void mergedAndHiddenAreLeftOut() {
        JsonNode kept = added("name", "Kept");
        JsonNode merged = added("name", "Merged");
        JsonNode hidden = added("name", "Hidden");
        db.sql("update customer set merged_into_id = cast(:k as uuid) where id = cast(:id as uuid)")
                .param("k", kept.path("id").asString("")).param("id", merged.path("id").asString("")).update();
        db.sql("update customer set hidden_at = now() where id = cast(:id as uuid)")
                .param("id", hidden.path("id").asString("")).update();
        assertThat(found("")).containsExactly("Kept");
    }

    @Test
    void pagesWhileAdding() {
        for (int i = 1; i <= 5; i++) {
            added("name", "C" + i);
        }
        List<String> names = new ArrayList<>();
        String cursor = "";
        for (int size : new int[] {2, 2, 1}) {
            JsonNode page = call("GET", CUSTOMERS + "?limit=2" + cursor, shop.owner(), null).json();
            assertThat(page.path("items")).hasSize(size);
            names.addAll(page.path("items").findValuesAsString("name"));
            cursor = "&cursor=" + page.path("nextCursor").asString("");
            if (names.size() == 2) {
                added("name", "New 1");
                added("name", "New 2");
            }
        }
        assertThat(names).containsExactly("C5", "C4", "C3", "C2", "C1");
    }

    @Test
    void listHasNoPan() {
        added("name", "Gift House", "gstin", "29AABCT1332L1ZA", "pan", "AABCT1332L");
        assertThat(call("GET", CUSTOMERS, shop.owner(), null).body()).contains("Gift House").doesNotContain("AABCT1332L");
        String goldsmith = addMember(shop.id(), "GOLDSMITH").token();
        refused(call("GET", CUSTOMERS, goldsmith, null), 403, "NOT_ALLOWED");
        refused(save(CUSTOMERS, goldsmith, UUID.randomUUID(), fields("name", "X")), 403, "NOT_ALLOWED");
    }
}
