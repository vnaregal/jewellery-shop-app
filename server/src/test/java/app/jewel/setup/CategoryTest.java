package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CategoryTest extends HttpTest {

    private static final String CATEGORIES = "/api/v1/settings/categories";

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private Response add(Object... fields) {
        return call("POST", CATEGORIES, shop.owner(), fields(fields));
    }

    private JsonNode added(Object... fields) {
        Response r = add(fields);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json();
    }

    private Response change(JsonNode type, Object... fields) {
        return call("PATCH", CATEGORIES + "/" + type.path("id").asString(""), shop.owner(),
                body(type.path("version").asInt(), fields));
    }

    @Test
    void addAndChange() {
        JsonNode ring = added("nameEn", "Ring", "nameKn", "ಉಂಗುರ", "hsn", "7113", "wastageType", "PERCENT",
                "wastageValue", "8.5", "makingRate", "500", "minMaking", "800");
        assertThat(ring.path("nameKn").asString("")).isEqualTo("ಉಂಗುರ");
        assertThat(ring.path("wastageValue").asString("")).isEqualTo("8.500");
        assertThat(ring.path("makingRate").asString("")).isEqualTo("500.00");
        JsonNode plain = added("nameEn", "Coin");
        assertThat(plain.path("wastageType").asString("")).isEqualTo("PERCENT");
        assertThat(plain.path("minMaking").asString("")).isEqualTo("0.00");
        JsonNode next = change(ring, "makingRate", "550", "nameKn", null).json();
        assertThat(next.path("makingRate").asString("")).isEqualTo("550.00");
        assertThat(next.path("nameKn").isNull()).isTrue();
        assertThat(next.path("minMaking").asString("")).isEqualTo("800.00");
        refused(change(ring, "makingRate", "1"), 409, "VERSION_CHANGED");
        Response list = call("GET", CATEGORIES, shop.owner(), null);
        assertThat(list.json().path("items").findValuesAsString("nameEn")).containsExactly("Chain", "Coin", "Ring");
        assertThat(audit(shop.id())).extracting(Audited::action)
                .containsExactly("CATEGORY_ADDED", "CATEGORY_ADDED", "CATEGORY_CHANGED");
    }

    @Test
    void oneNameOnce() {
        refused(add("nameEn", "Chain"), 409, "NAME_IN_USE");
        refused(change(added("nameEn", "Ring"), "nameEn", "Chain"), 409, "NAME_IN_USE");
    }

    @Test
    void hsnLengths() {
        for (String good : List.of("7113", "711319", "71131910")) {
            added("nameEn", "T" + good, "hsn", good);
        }
        for (String bad : List.of("711", "71131", "7113191", "711A")) {
            refused(add("nameEn", "T" + bad, "hsn", bad), 400, "FIELD_INVALID");
        }
    }

    @Test
    void wastage() {
        added("nameEn", "A", "wastageType", "PERCENT", "wastageValue", "100");
        refused(add("nameEn", "B", "wastageType", "PERCENT", "wastageValue", "100.001"), 400, "FIELD_INVALID");
        JsonNode grams = added("nameEn", "C", "wastageType", "GRAMS", "wastageValue", "150");
        refused(change(grams, "wastageType", "PERCENT"), 400, "FIELD_INVALID");
    }

    @Test
    void roles() {
        String staff = addMember(shop.id(), "STAFF").token();
        assertThat(call("GET", CATEGORIES, staff, null).json().path("items")).hasSize(1);
        refused(call("POST", CATEGORIES, staff, fields("nameEn", "Ring")), 403, "NOT_ALLOWED");
        refused(call("GET", CATEGORIES, addMember(shop.id(), "GOLDSMITH").token(), null), 403, "NOT_ALLOWED");
    }
}
