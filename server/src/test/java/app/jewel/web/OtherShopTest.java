package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Contract;
import app.jewel.testsupport.HttpTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** An ID of another shop is as good as one that does not exist (AC-01). A new path with an ID must be added here. */
class OtherShopTest extends HttpTest {

    private static final String API = "/api/v1";
    private static final List<String> TABLES =
            List.of("carat", "category", "membership", "customer", "daily_rate", "shop_settings", "audit_log");

    /** One call: the row whose ID it takes, and a body that is good for a new row. */
    private record Try(Supplier<UUID> id, Map<String, Object> body) {
    }

    private Shop theirs;

    private UUID first(String table) {
        return db.sql("select id from " + table + " where tenant_id = :t order by id limit 1").param("t", theirs.id())
                .query(UUID.class).single();
    }

    private Map<String, Try> tries() {
        UUID staff = addMember(theirs.id(), "STAFF").id();
        Map<String, Try> out = new LinkedHashMap<>();
        out.put("PATCH /settings/carats/{id}", new Try(() -> first("carat"), body(0, "active", false)));
        out.put("PATCH /settings/categories/{id}", new Try(() -> first("category"), body(0, "active", false)));
        out.put("PATCH /users/{id}", new Try(() -> staff, body(0, "name", "Changed")));
        out.put("POST /users/{id}/sign-out", new Try(() -> staff, null));
        out.put("GET /customers/{id}", new Try(() -> first("customer"), null));
        out.put("PATCH /customers/{id}", new Try(() -> first("customer"), body(0, "name", "Changed")));
        return out;
    }

    private List<String> everything(UUID shop) {
        List<String> out = new ArrayList<>();
        for (String table : TABLES) {
            out.addAll(db.sql("select x::text from " + table + " x where tenant_id = :t order by 1").param("t", shop)
                    .query(String.class).list());
        }
        out.addAll(db.sql("select d.id::text || coalesce(d.revoked_at::text, '') from device d "
                + "join membership m on m.app_user_id = d.app_user_id where m.tenant_id = :t order by 1")
                .param("t", shop).query(String.class).list());
        out.addAll(db.sql("select id::text || coalesce(ended_at::text, '') from session where tenant_id = :t order by 1")
                .param("t", shop).query(String.class).list());
        return out;
    }

    @Test
    void anotherShopsId() {
        Shop mine = newShop();
        theirs = newShop();
        fx.customer(mine.id());
        fx.customer(theirs.id());
        Map<String, Try> tries = tries();
        Set<String> documented = Contract.get().calls(false).stream()
                .filter(c -> c.contains("{") && !c.contains("/platform/")).collect(Collectors.toSet());
        assertThat(tries.keySet()).map(c -> c.replace(" ", " " + API)).containsExactlyInAnyOrderElementsOf(documented);

        List<String> before = everything(theirs.id());
        List<String> mineBefore = everything(mine.id());
        tries.forEach((call, t) -> {
            String[] p = call.split(" ");
            String path = API + p[1].replace("{id}", t.id().get().toString());
            Response r = call(p[0], path, mine.owner(), t.body());
            assertThat(r.status() + r.code()).as(call + " " + r.body()).isEqualTo("404NOT_FOUND");
        });
        refused(call("POST", API + "/rates", mine.owner(),
                Map.of("caratId", first("carat").toString(), "rate", "10000")), 404, "NOT_FOUND");
        assertThat(call("GET", API + "/rates?carat=" + first("carat"), mine.owner(), null).json().path("items")).isEmpty();
        assertThat(everything(theirs.id())).isEqualTo(before);
        assertThat(everything(mine.id())).isEqualTo(mineBefore);

        // The same calls work for the shop the rows belong to, so the bodies above are good.
        tries.forEach((call, t) -> {
            String[] p = call.split(" ");
            Response r = call(p[0], API + p[1].replace("{id}", t.id().get().toString()), theirs.owner(), t.body());
            assertThat(r.status()).as(call + " " + r.body()).isIn(200, 204);
        });
    }

    @Test
    void platformCallsWithAnUnknownId() {
        String admin = administrator();
        Map<String, Map<String, Object>> bodies = Map.of(
                "PATCH /platform/plans/{id}", body(0, "active", false),
                "PATCH /platform/shops/{id}", body(0, "status", "BLOCKED", "reason", "Not paid"),
                "PATCH /platform/shops/{id}/owner", fields("mobile", "9876543210", "reason", "New number"));
        assertThat(bodies.keySet()).map(c -> c.replace(" ", " " + API)).containsExactlyInAnyOrderElementsOf(
                Contract.get().calls(false).stream().filter(c -> c.contains("{") && c.contains("/platform/")).toList());
        bodies.forEach((call, body) -> refused(call(call.split(" ")[0],
                API + call.split(" ")[1].replace("{id}", UUID.randomUUID().toString()), admin, body), 404, "NOT_FOUND"));
    }
}
