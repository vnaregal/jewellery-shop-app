package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.LogCapture;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Saves and refused saves of shops, users and customers leave no personal details in the log (LLD 11). */
class ShopLogPrivacyTest extends HttpTest {

    private static final String API = "/api/v1";
    private static final String PAN = "ZQXWV1332L";
    private static final String GSTIN = "29ZQXWV1332L1ZA";

    private static void done(Response r, int status) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
    }

    @Test
    void nothingPersonalIsLogged() {
        String digits = newMobile().substring(3);
        String other = newMobile().substring(3);
        List<String> secrets = List.of("Qwertina", "Zanzibar Lane", "qwertina@example.com", PAN, GSTIN, digits, other);
        try (LogCapture log = new LogCapture()) {
            String admin = administrator();
            UUID plan = UUID.randomUUID();
            db.sql("insert into plan (id, name, monthly_price) values (:id, :n, 999)").param("id", plan)
                    .param("n", "Plan " + plan).update();
            Map<String, Object> shop = fields("name", "Qwertina Jewellers", "address", "1 Zanzibar Lane", "stateCode", "29",
                    "phone", "0836 5550100", "gstin", GSTIN, "ownerName", "Qwertina", "ownerMobile", digits,
                    "planId", plan.toString(), "startsOn", "2027-01-01", "endsOn", "2027-12-31");
            UUID key = UUID.randomUUID();
            Response created = save(API + "/platform/shops", admin, key, shop);
            done(created, 201);
            UUID id = UUID.fromString(created.json().path("id").asString(""));
            shop.put("endsOn", "2026-01-01");
            done(save(API + "/platform/shops", admin, key, shop), 400);
            shop.put("endsOn", "2028-12-31");
            done(save(API + "/platform/shops", admin, key, shop), 409);
            done(call("PATCH", API + "/platform/shops/" + id + "/owner", admin,
                    fields("mobile", digits + "x", "reason", "Qwertina asked")), 400);

            String owner = tokenOf(db.sql("select id from membership where tenant_id = :t").param("t", id)
                    .query(UUID.class).single());
            done(call("PATCH", API + "/settings", owner, body(0, "email", "qwertina@example.com", "pan", PAN)), 200);
            done(call("PATCH", API + "/settings", owner, body(0, "pan", PAN + "1", "gstin", GSTIN)), 400);
            done(call("PATCH", API + "/settings", owner, body(1, "gstin", "X" + GSTIN)), 400);
            Map<String, Object> user = fields("name", "Qwertina", "mobile", other, "role", "STAFF");
            done(call("POST", API + "/users", owner, user), 201);
            done(call("POST", API + "/users", owner, user), 409);

            Map<String, Object> customer = fields("name", "Qwertina", "mobile", other, "address", "2 Zanzibar Lane",
                    "deliveryAddress", "3 Zanzibar Lane", "email", "qwertina@example.com", "pan", PAN, "gstin", GSTIN);
            Response added = save(API + "/customers", owner, UUID.randomUUID(), customer);
            done(added, 201);
            JsonNode c = added.json();
            String path = API + "/customers/" + c.path("id").asString("");
            done(call("PATCH", path, owner, body(0, "address", "4 Zanzibar Lane")), 200);
            done(call("PATCH", path, owner, body(0, "address", "5 Zanzibar Lane")), 409);
            customer.put("pan", PAN + "1");
            done(save(API + "/customers", owner, UUID.randomUUID(), customer), 400);
            done(call("GET", API + "/customers?text=Qwertina", owner, null), 200);
            done(call("GET", API + "/customers?text=" + other, owner, null), 200);
            done(send("POST", API + "/customers", owner, "{\"name\":\"Qwertina\", broken", Map.of()), 400);
            call("GET", "/test/fail", null, null); // proves that the capture works

            assertThat(log.lines()).anyMatch(l -> l.contains("secret"));
            for (String secret : secrets) {
                assertThat(log.lines()).as(secret).noneMatch(l -> l.contains(secret));
            }
        }
    }
}
