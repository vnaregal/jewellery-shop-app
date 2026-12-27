package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CaratTest extends HttpTest {

    private static final String CARATS = "/api/v1/settings/carats";

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private Response add(Object... fields) {
        return call("POST", CARATS, shop.owner(), fields(fields));
    }

    private JsonNode added(Object... fields) {
        Response r = add(fields);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json();
    }

    private Response change(JsonNode carat, int version, Object... fields) {
        return call("PATCH", CARATS + "/" + carat.path("id").asString(""), shop.owner(), body(version, fields));
    }

    private List<JsonNode> all(String token) {
        Response r = call("GET", CARATS, token, null);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        List<JsonNode> out = new ArrayList<>();
        r.json().path("items").forEach(out::add);
        return out;
    }

    @Test
    void addAndList() {
        JsonNode c = added("metal", "GOLD", "code", "14k", "fineness", "585");
        assertThat(c.path("code").asString("")).isEqualTo("14K");
        assertThat(c.path("fineness").asString("")).isEqualTo("585.0");
        assertThat(c.path("active").asBoolean()).isTrue();
        assertThat(all(shop.owner())).extracting(n -> n.path("code").asString(""))
                .containsExactly("24K", "22K", "18K", "14K");
        assertThat(audit(shop.id())).extracting(Audited::action).containsExactly("CARAT_ADDED");
    }

    @Test
    void oneCodeForEachMetal() {
        refused(add("metal", "GOLD", "code", "22K", "fineness", "916"), 409, "NAME_IN_USE");
        added("metal", "SILVER", "code", "22K", "fineness", "916");
    }

    @Test
    void refusedValues() {
        for (String fineness : List.of("0", "0.0", "1000", "916.55", "-1")) {
            Response r = add("metal", "GOLD", "code", "14K", "fineness", fineness);
            refused(r, 400, "FIELD_INVALID");
            assertThat(r.json().path("fields").has("fineness")).as(fineness).isTrue();
        }
        Response empty = add();
        assertThat(empty.json().path("fields").propertyNames()).containsExactlyInAnyOrder("metal", "code", "fineness");
        added("metal", "GOLD", "code", "PURE", "fineness", "999.9");
    }

    /** Every rate already entered belongs to the carat, so 22K can never become 18K. */
    @Test
    void whatItIsCannotChange() {
        JsonNode c = all(shop.owner()).get(1);
        for (Object[] field : new Object[][] {{"code", "18K"}, {"metal", "SILVER"}}) {
            refused(change(c, 0, field), 400, "FIELD_INVALID");
        }
        assertThat(change(c, 0, "fineness", "917", "sortOrder", 9).json().path("fineness").asString("")).isEqualTo("917.0");
        assertThat(all(shop.owner()).getLast().path("code").asString("")).isEqualTo("22K");
    }

    @Test
    void switchedOffStaysInTheList() {
        JsonNode c = all(shop.owner()).get(0);
        Response off = change(c, 0, "active", false);
        assertThat(off.json().path("version").asInt()).isEqualTo(1);
        assertThat(all(shop.owner())).hasSize(3).first().satisfies(n -> assertThat(n.path("active").asBoolean()).isFalse());
        refused(change(c, 0, "active", true), 409, "VERSION_CHANGED");
        assertThat(change(c, 1, "active", false).json().path("version").asInt()).as("nothing changed").isEqualTo(1);
        assertThat(audit(shop.id())).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("CARAT_CHANGED");
            assertThat(a.after().toString()).isEqualTo("{\"active\":false}");
        });
    }

    @Test
    void unknownOrBadId() {
        refused(call("PATCH", CARATS + "/" + java.util.UUID.randomUUID(), shop.owner(), body(0)), 404, "NOT_FOUND");
        refused(call("PATCH", CARATS + "/22K", shop.owner(), body(0)), 400, "FIELD_INVALID");
    }

    @Test
    void staffRead() {
        String staff = addMember(shop.id(), "STAFF").token();
        assertThat(all(staff)).hasSize(3);
        refused(call("POST", CARATS, staff, fields("metal", "GOLD", "code", "9K", "fineness", "375")), 403, "NOT_ALLOWED");
        refused(call("GET", CARATS, addMember(shop.id(), "GOLDSMITH").token(), null), 403, "NOT_ALLOWED");
    }
}
