package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Contract;
import app.jewel.testsupport.HttpTest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Who may use each call, written from the design and not from the code. A new call must be added here. */
class RolesTest extends HttpTest {

    private static final String API = "/api/v1";
    private static final Set<String> EVERYONE = Set.of("PLATFORM_ADMIN", "OWNER", "STAFF", "GOLDSMITH");
    private static final Set<String> ADMINISTRATOR = Set.of("PLATFORM_ADMIN");
    private static final Set<String> OWNER = Set.of("OWNER");
    private static final Set<String> OWNER_AND_STAFF = Set.of("OWNER", "STAFF");

    private static final Map<String, Set<String>> ALLOWED = new LinkedHashMap<>();

    private static void allow(Set<String> roles, String... calls) {
        for (String call : calls) {
            ALLOWED.put(call.replace(" ", " " + API), roles);
        }
    }

    static {
        allow(EVERYONE, "POST /auth/refresh", "POST /auth/select-shop", "POST /auth/logout", "GET /me");
        allow(ADMINISTRATOR, "GET /platform/plans", "POST /platform/plans", "PATCH /platform/plans/{id}",
                "GET /platform/shops", "POST /platform/shops", "PATCH /platform/shops/{id}",
                "PATCH /platform/shops/{id}/owner");
        allow(OWNER, "GET /settings", "PATCH /settings", "POST /settings/carats", "PATCH /settings/carats/{id}",
                "POST /settings/categories", "PATCH /settings/categories/{id}", "GET /settings/tax-rules",
                "POST /settings/tax-rules", "GET /users", "POST /users", "PATCH /users/{id}", "POST /users/{id}/sign-out",
                "POST /orders/{id}/items/{itemId}/reprice", "POST /invoices/{id}/cancel",
                "POST /payments/{id}/refund", "POST /payments/{id}/reverse",
                "POST /customers/{id}/merge", "POST /customers/{id}/hide");
        allow(OWNER_AND_STAFF, "GET /settings/carats", "GET /settings/categories", "GET /rates", "POST /rates",
                "GET /rates/current", "GET /customers", "POST /customers", "GET /search", "GET /customers/{id}", "GET /customers/{id}/jobs", "PATCH /customers/{id}",
                "POST /calculations/preview", "POST /orders", "GET /orders", "GET /orders/{id}", "PATCH /orders/{id}",
                "POST /orders/{id}/items/{itemId}/complete",
                "POST /orders/{id}/items/{itemId}/assign",
                "GET /users/goldsmiths",
                "POST /orders/{id}/cancel",
                "POST /orders/{id}/items",
                "PATCH /orders/{id}/items/{itemId}",
                "POST /orders/{id}/items/{itemId}/estimates",
                "POST /orders/{id}/items/{itemId}/cancel",
                "POST /orders/{id}/confirm",
                "POST /orders/{id}/deliver", "GET /payments", "POST /payments", "GET /old-gold", "POST /old-gold",
                "GET /invoices", "POST /invoices", "GET /invoices/{id}");
        allow(Set.of("GOLDSMITH"), "GET /jobs/assigned", "GET /jobs/assigned/{itemId}");
        allow(Set.of("OWNER", "STAFF", "GOLDSMITH"), "POST /orders/{id}/items/{itemId}/progress");
    }

    @Test
    void everyCallIsListed() {
        Set<String> needAToken = new TreeSet<>(Contract.get().calls(false));
        needAToken.removeAll(Contract.get().calls(true));
        assertThat(ALLOWED.keySet()).containsExactlyInAnyOrderElementsOf(needAToken);
    }

    @Test
    void onlyTheseRoles() {
        Shop shop = newShop();
        db.sql("update shop_settings set staff_can_enter_rates = true where tenant_id = :t").param("t", shop.id()).update();
        Map<String, String> tokens = new HashMap<>(Map.of("PLATFORM_ADMIN", administrator(), "OWNER", shop.owner()));
        tokens.put("STAFF", addMember(shop.id(), "STAFF").token());
        tokens.put("GOLDSMITH", addMember(shop.id(), "GOLDSMITH").token());
        ALLOWED.forEach((call, allowed) -> {
            if (allowed.equals(EVERYONE)) {
                return; // SessionTest and BlockedShopTest use these with every kind of person
            }
            String method = call.substring(0, call.indexOf(' '));
            String path = call.substring(call.indexOf(' ') + 1).replaceAll("\\{[a-zA-Z]+}", UUID.randomUUID().toString());
            tokens.forEach((role, token) -> {
                Response r = call(method, path, token, method.equals("GET") ? null : Map.of());
                if (allowed.contains(role)) {
                    assertThat(r.status()).as(role + " " + call + " " + r.body()).isNotIn(401, 403);
                } else {
                    assertThat(r.status()).as(role + " " + call + " " + r.body()).isEqualTo(403);
                    assertThat(r.code()).as(role + " " + call).isEqualTo("NOT_ALLOWED");
                }
            });
        });
    }
}
