package app.jewel.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PlanTest extends HttpTest {

    private static final String PLANS = "/api/v1/platform/plans";

    @Test
    void addChangeAndSwitchOff() {
        String admin = administrator();
        String name = "Standard " + UUID.randomUUID();
        Response r = call("POST", PLANS, admin, fields("name", name, "monthlyPrice", "999"));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode plan = r.json();
        assertThat(plan.path("monthlyPrice").asString("")).isEqualTo("999.00");
        String path = PLANS + "/" + plan.path("id").asString("");
        JsonNode off = call("PATCH", path, admin, body(0, "active", false)).json();
        assertThat(off.path("active").asBoolean()).isFalse();
        assertThat(off.path("version").asInt()).isEqualTo(1);
        refused(call("PATCH", path, admin, body(0, "monthlyPrice", "1")), 409, "VERSION_CHANGED");
        assertThat(call("PATCH", path, admin, body(1)).json().path("version").asInt()).isEqualTo(1);
        assertThat(call("GET", PLANS, admin, null).json().path("items").findValuesAsString("name")).contains(name);
        assertThat(db.sql("select action from platform_audit where new_value::text like :n or old_value::text like :n "
                + "order by id").param("n", "%" + name + "%").query(String.class).list())
                .containsExactly("PLAN_ADDED", "PLAN_CHANGED");
        refused(call("POST", PLANS, admin, fields("name", name, "monthlyPrice", "1")), 409, "NAME_IN_USE");
        refused(call("PATCH", PLANS + "/" + UUID.randomUUID(), admin, body(0)), 404, "NOT_FOUND");
    }

    @Test
    void onlyTheAdministrator() {
        refused(call("GET", PLANS, newShop().owner(), null), 403, "NOT_ALLOWED");
        refused(call("POST", PLANS, newShop().owner(), fields()), 403, "NOT_ALLOWED");
    }
}
