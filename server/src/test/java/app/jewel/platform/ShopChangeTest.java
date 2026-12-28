package app.jewel.platform;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ShopChangeTest extends HttpTest {

    private Shop shop;
    private String admin;
    private String path;

    @BeforeEach
    void aShop() {
        shop = newShop();
        admin = administrator();
        path = "/api/v1/platform/shops/" + shop.id();
    }

    private Response change(int version, Object... fields) {
        return call("PATCH", path, admin, body(version, fields));
    }

    private UUID newPlan(boolean active) {
        UUID id = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price, active) values (:id, :n, 999, :a)").param("id", id)
                .param("n", "Plan " + id).param("a", active).update();
        return id;
    }

    private List<Map<String, Object>> platformAudit() {
        return db.sql("select action, reason, new_value::text as value from platform_audit where tenant_id = :t order by id")
                .param("t", shop.id()).query().listOfRows();
    }

    @Test
    void blockAndReactivate() {
        refused(change(0, "status", "BLOCKED"), 422, "REASON_NEEDED");
        refused(change(0, "status", "BLOCKED", "reason", "  "), 422, "REASON_NEEDED");
        Response blocked = change(0, "status", "BLOCKED", "reason", "Not paid");
        assertThat(blocked.json().path("status").asString("")).isEqualTo("BLOCKED");
        assertThat(blocked.json().path("version").asInt()).isEqualTo(1);
        refused(me(shop.owner()), 403, "SHOP_BLOCKED");
        refused(change(0, "status", "ACTIVE", "reason", "Paid"), 409, "VERSION_CHANGED");
        assertThat(change(1, "status", "ACTIVE", "reason", "Paid").status()).isEqualTo(200);
        assertThat(me(shop.owner()).status()).isEqualTo(200);
        assertThat(change(2, "status", "ACTIVE", "reason", "Again").json().path("version").asInt()).isEqualTo(2);
        assertThat(platformAudit()).extracting(r -> r.get("action") + ": " + r.get("reason"))
                .containsExactly("SHOP_BLOCKED: Not paid", "SHOP_REACTIVATED: Paid");
    }

    @Test
    void renew() {
        UUID plan = newPlan(true);
        JsonNode wrong = change(0, "planId", plan, "startsOn", "2027-01-01", "endsOn", "2036-12-31").json();
        assertThat(wrong.path("planEndsOn").asString("")).isEqualTo("2036-12-31");
        JsonNode right = change(1, "planId", plan, "startsOn", "2027-01-01", "endsOn", "2027-12-31").json();
        assertThat(right.path("planEndsOn").asString("")).isEqualTo("2027-12-31");
        assertThat(me(shop.owner()).json().path("planEndsOn").asString("")).isEqualTo("2027-12-31");
        assertThat(platformAudit()).extracting(r -> r.get("action")).containsExactly("PLAN_RECORDED", "PLAN_RECORDED");
        refused(change(1, "planId", plan, "startsOn", "2028-01-01", "endsOn", "2028-12-31"), 409, "VERSION_CHANGED");
    }

    @Test
    void switchedOffPlan() {
        UUID plan = newPlan(true);
        change(0, "planId", plan, "startsOn", "2027-01-01", "endsOn", "2037-12-31");
        db.sql("update plan set active = false where id = :id").param("id", plan).update();
        assertThat(me(shop.owner()).json().path("planEndsOn").asString("")).isEqualTo("2037-12-31");
        refused(change(1, "planId", plan, "startsOn", "2028-01-01", "endsOn", "2038-12-31"), 400, "FIELD_INVALID");
    }

    @Test
    void eitherOr() {
        UUID plan = newPlan(true);
        refused(change(0), 400, "FIELD_INVALID");
        refused(change(0, "status", "BLOCKED", "reason", "x", "planId", plan, "startsOn", "2027-01-01", "endsOn",
                "2027-12-31"), 400, "FIELD_INVALID");
        refused(change(0, "planId", plan), 400, "FIELD_INVALID");
        refused(change(0, "planId", plan, "startsOn", "2027-01-02", "endsOn", "2027-01-01"), 400, "FIELD_INVALID");
        refused(call("PATCH", "/api/v1/platform/shops/" + UUID.randomUUID(), admin,
                body(0, "status", "BLOCKED", "reason", "x")), 404, "NOT_FOUND");
        refused(call("PATCH", path, shop.owner(), body(0, "status", "BLOCKED", "reason", "x")), 403, "NOT_ALLOWED");
    }

    private Response owner(Object... fields) {
        return call("PATCH", path + "/owner", admin, fields(fields));
    }

    @Test
    void ownerNumber() {
        Phone phone = signIn(shop.ownerMobile(), "2580");
        String next = newMobile();
        refused(owner("mobile", next), 422, "REASON_NEEDED");
        assertThat(owner("mobile", next.substring(3), "reason", "Lost phone, checked by call").status()).isEqualTo(204);
        refused(me(phone.token()), 401, "SESSION_ENDED");
        refused(enterPin(phone.phoneKey(), "2580"), 401, "OTP_NEEDED");
        Response opened = firstPin(setupToken(next), "2580");
        assertThat(opened.json().path("chosenMembershipId").asString("")).isEqualTo(shop.ownerId().toString());
        assertThat(owner("mobile", next, "reason", "Same number").status()).isEqualTo(204);
        assertThat(platformAudit()).singleElement().satisfies(r -> {
            assertThat(r.get("action")).isEqualTo("OWNER_NUMBER_CHANGED");
            assertThat(r.get("reason")).isEqualTo("Lost phone, checked by call");
            assertThat((String) r.get("value")).contains(next, shop.ownerId().toString());
        });
        assertThat(db.sql("select old_value ->> 'mobile' from platform_audit where tenant_id = :t").param("t", shop.id())
                .query(String.class).single()).as("the number to give it back to").isEqualTo(shop.ownerMobile());
        Member staff = addMember(shop.id(), "STAFF");
        refused(owner("mobile", staff.mobile(), "reason", "x"), 409, "MOBILE_IN_USE");
        refused(call("PATCH", "/api/v1/platform/shops/" + UUID.randomUUID() + "/owner", admin,
                fields("mobile", newMobile(), "reason", "x")), 404, "NOT_FOUND");
        refused(call("PATCH", path + "/owner", staff.token(), fields()), 403, "NOT_ALLOWED");
    }

    @Test
    void twoOwners() {
        Member second = addMember(shop.id(), "OWNER");
        String next = newMobile();
        Response which = owner("mobile", next, "reason", "x");
        refused(which, 409, "OWNER_NEEDED");
        assertThat(which.json().path("params").path("owners").findValuesAsString("id"))
                .containsExactlyInAnyOrder(shop.ownerId().toString(), second.id().toString());
        assertThat(owner("mobile", next, "reason", "x", "ownerId", second.id()).status()).isEqualTo(204);
        assertThat(mobileOf(second.id())).isEqualTo(next);
        assertThat(mobileOf(shop.ownerId())).isEqualTo(shop.ownerMobile());
        for (UUID other : List.of(addMember(shop.id(), "STAFF").id(), newShop().ownerId())) {
            refused(owner("mobile", newMobile(), "reason", "x", "ownerId", other), 404, "NOT_FOUND");
        }
    }
}
