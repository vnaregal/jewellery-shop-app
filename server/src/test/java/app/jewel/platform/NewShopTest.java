package app.jewel.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class NewShopTest extends HttpTest {

    private static final String SHOPS = "/api/v1/platform/shops";

    private String admin;
    private UUID plan;
    private String ownerMobile;

    @BeforeEach
    void anAdministratorAndAPlan() {
        admin = administrator();
        plan = newPlan(true);
        ownerMobile = newMobile();
    }

    private UUID newPlan(boolean active) {
        UUID id = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price, active) values (:id, :n, 999, :a)").param("id", id)
                .param("n", "Plan " + id).param("a", active).update();
        return id;
    }

    /** {@code changes} are name and value in turn. */
    private Map<String, Object> details(Object... changes) {
        Map<String, Object> out = fields("name", "Sri Lakshmi Jewellers", "address", "Market Road\nHubballi",
                "stateCode", "29", "phone", "0836 555 0100", "ownerName", "Ramesh", "ownerMobile", ownerMobile,
                "planId", plan.toString(), "startsOn", "2027-01-01", "endsOn", "2027-12-31");
        out.putAll(fields(changes));
        return out;
    }

    private Response create(UUID key, Object... changes) {
        return save(SHOPS, admin, key, details(changes));
    }

    private String created(UUID key, Object... changes) {
        Response r = create(key, changes);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json().path("id").asString("");
    }

    private int rows(String table, UUID shop) {
        return db.sql("select count(*) from " + table + " where " + (table.equals("tenant") ? "id" : "tenant_id") + " = :t")
                .param("t", shop).query(Integer.class).single();
    }

    @Test
    void ownerCanStart() {
        created(UUID.randomUUID());
        String owner = signIn(ownerMobile, "2580").token();
        JsonNode me = me(owner).json();
        assertThat(me.path("name").asString("")).isEqualTo("Ramesh");
        assertThat(me.path("role").asString("")).isEqualTo("OWNER");
        assertThat(me.path("shop").path("name").asString("")).isEqualTo("Sri Lakshmi Jewellers");
        assertThat(me.path("planEndsOn").asString("")).isEqualTo("2027-12-31");
        JsonNode s = call("GET", "/api/v1/settings", owner, null).json();
        assertThat(s.path("legalName").asString("")).isEqualTo("Sri Lakshmi Jewellers");
        assertThat(s.path("address").asString("")).isEqualTo("Market Road\nHubballi");
        assertThat(s.path("billPrefix").asString("")).isEqualTo("INV");
        assertThat(s.path("repairSac").asString("")).isEqualTo("998722");
        assertThat(s.path("cashLimit").asString("")).isEqualTo("200000.00");
        assertThat(s.path("setupMissing").toString()).isEqualTo("[\"MAKING_CHARGES\"]");
        List<String> carats = new ArrayList<>();
        call("GET", "/api/v1/settings/carats", owner, null).json().path("items").forEach(c -> carats.add(
                c.path("metal").asString("") + " " + c.path("code").asString("") + " " + c.path("fineness").asString("")));
        assertThat(carats).containsExactly("GOLD 24K 999.0", "GOLD 22K 916.0", "GOLD 18K 750.0");
        List<String> types = new ArrayList<>();
        for (JsonNode t : call("GET", "/api/v1/settings/categories", owner, null).json().path("items")) {
            types.add(t.path("nameEn").asString("") + " " + t.path("nameKn").asString(""));
            assertThat(t.path("hsn").asString("")).isEqualTo("7113");
            assertThat(t.path("wastageValue").asString("")).isEqualTo("0.000");
            assertThat(t.path("makingRate").asString("")).isEqualTo("0.00");
            assertThat(t.path("minMaking").asString("")).isEqualTo("0.00");
        }
        assertThat(types).containsExactlyInAnyOrder("Chain ಸರ", "Ring ಉಂಗುರ", "Necklace ಹಾರ", "Earrings ಕಿವಿಯೋಲೆ",
                "Bangle ಬಳೆ", "Pendant ಪದಕ");
        assertThat(call("GET", "/api/v1/settings/tax-rules", owner, null).json().path("items")).isEmpty();
    }

    @Test
    void knownOwner() {
        ownerMobile = newShop().ownerMobile();
        created(UUID.randomUUID());
        assertThat(firstPin(setupToken(ownerMobile), "2580").json().path("shops")).hasSize(2);
    }

    @Test
    void sameKeyAgainTheNextDay() {
        UUID key = UUID.randomUUID();
        String first = created(key, "gstin", "29AABCT1332L1ZT");
        clock.advance(Duration.ofHours(25));
        admin = administrator();
        Response again = create(key, "gstin", "29AABCT1332L1ZT");
        assertThat(again.status()).isEqualTo(201);
        assertThat(again.json().path("id").asString("")).isEqualTo(first);
        assertThat(again.json().path("warnings")).hasSize(1);
        UUID shop = UUID.fromString(first);
        for (String table : List.of("tenant", "subscription", "shop_settings", "membership")) {
            assertThat(rows(table, shop)).as(table).isEqualTo(1);
        }
        refused(create(key, "gstin", "29AABCT1332L1ZT", "name", "Another"), 409, "KEY_REUSED");
    }

    @Test
    void theKeyIsNeededAndOurs() {
        Response none = call("POST", SHOPS, admin, details());
        refused(none, 400, "FIELD_INVALID");
        assertThat(none.json().path("fields").has("Idempotency-Key")).isTrue();
        refused(create(fx.shop()), 409, "KEY_REUSED");
    }

    @Test
    void manyAtOnce() {
        UUID key = UUID.randomUUID();
        List<String> ids = atOnce(5, () -> created(key));
        assertThat(ids).hasSize(5).containsOnly(ids.getFirst());
        assertThat(rows("subscription", UUID.fromString(ids.getFirst()))).isEqualTo(1);
    }

    @Test
    void failsHalfWay() throws Exception {
        UUID key = UUID.randomUUID();
        try (Connection other = TestDb.get().owner().getConnection()) {
            other.setAutoCommit(false);
            try (var insert = other.prepareStatement("insert into app_user (mobile) values (?)")) {
                insert.setString(1, ownerMobile);
                insert.executeUpdate();
            }
            refused(create(key), 500, "UNEXPECTED"); // adding the owner waits for the other one, then gives up
            other.rollback();
        }
        for (String table : List.of("tenant", "subscription", "shop_settings", "carat", "membership", "platform_audit")) {
            assertThat(rows(table, key)).as(table).isZero();
        }
        assertThat(created(key)).isNotEmpty();
    }

    @Test
    void refusedValues() {
        refusedField("endsOn", create(UUID.randomUUID(), "endsOn", "2026-12-31"));
        refusedField("planId", create(UUID.randomUUID(), "planId", newPlan(false).toString()));
        refusedField("planId", create(UUID.randomUUID(), "planId", UUID.randomUUID().toString()));
        refusedField("ownerMobile", create(UUID.randomUUID(), "ownerMobile", "12345"));
        refused(create(UUID.randomUUID(), "gstin", "29AABCT1332L1XT"), 400, "GSTIN_FORMAT");
        Response warned = create(UUID.randomUUID(), "gstin", "29AABCT1332L1ZT");
        assertThat(warned.json().path("warnings").path(0).path("code").asString("")).isEqualTo("GSTIN_CHECK");
    }

    private static void refusedField(String field, Response r) {
        refused(r, 400, "FIELD_INVALID");
        assertThat(r.json().path("fields").propertyNames()).containsExactly(field);
    }

    @Test
    void list() {
        String mark = "100% " + UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            ownerMobile = newMobile();
            created(UUID.randomUUID(), "name", "Nandi " + mark + " " + i % 2);
        }
        String text = java.net.URLEncoder.encode("nandi " + mark, java.nio.charset.StandardCharsets.UTF_8);
        Set<String> seen = new HashSet<>();
        String cursor = "";
        for (int size : new int[] {2, 2, 1}) {
            Response page = call("GET", SHOPS + "?limit=2&text=" + text + cursor, admin, null);
            assertThat(page.json().path("items")).as(page.body()).hasSize(size);
            page.json().path("items").forEach(s -> assertThat(seen.add(s.path("id").asString(""))).isTrue());
            assertThat(page.body()).doesNotContain("Market", "0836", "Ramesh");
            JsonNode next = page.json().path("nextCursor");
            assertThat(next.isNull()).isEqualTo(size == 1);
            cursor = "&cursor=" + next.asString("");
        }
        assertThat(call("GET", SHOPS + "?status=BLOCKED&text=" + text, admin, null).json().path("items")).isEmpty();
        assertThat(call("GET", SHOPS + "?status=ACTIVE&text=" + text, admin, null).json().path("items")).hasSize(5);
        assertThat(call("GET", SHOPS + "?text=_andi+" + text.substring(6), admin, null).json().path("items")).isEmpty();
        refused(call("GET", SHOPS + "?status=GONE", admin, null), 400, "FIELD_INVALID");
        refused(call("GET", SHOPS + "?limit=0", admin, null), 400, "FIELD_INVALID");
        refused(call("GET", SHOPS + "?cursor=x", admin, null), 400, "FIELD_INVALID");
        refused(call("GET", SHOPS + "?text=%00", admin, null), 400, "FIELD_INVALID");
    }

    @Test
    void onlyTheAdministrator() {
        String owner = newShop().owner();
        refused(call("GET", SHOPS, owner, null), 403, "NOT_ALLOWED");
        refused(save(SHOPS, owner, UUID.randomUUID(), details()), 403, "NOT_ALLOWED");
    }
}
