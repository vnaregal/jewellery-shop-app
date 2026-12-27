package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class UserTest extends HttpTest {

    private static final String USERS = "/api/v1/users";

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private Response add(String name, String mobile, String role) {
        return call("POST", USERS, shop.owner(), fields("name", name, "mobile", mobile, "role", role));
    }

    private JsonNode user(UUID id) {
        for (JsonNode u : call("GET", USERS, shop.owner(), null).json().path("items")) {
            if (u.path("id").asString("").equals(id.toString())) {
                return u;
            }
        }
        throw new AssertionError("no such user");
    }

    private Response change(UUID id, Object... fields) {
        return call("PATCH", USERS + "/" + id, shop.owner(), body(user(id).path("version").asInt(), fields));
    }

    private void changed(UUID id, Object... fields) {
        Response r = change(id, fields);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    private static List<String> shopNames(Response opened) {
        List<String> out = new ArrayList<>();
        opened.json().path("shops").forEach(s -> out.add(s.path("shopName").asString("")));
        return out;
    }

    private static String shopName(UUID id) {
        return "Shop " + id;
    }

    @Test
    void addedUserSignsIn() {
        String mobile = newMobile();
        Response r = add("Suma", mobile.substring(3), "STAFF");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        assertThat(r.json().path("mobile").asString("")).isEqualTo(mobile);
        assertThat(me(signIn(mobile, "2580").token()).json().path("role").asString("")).isEqualTo("STAFF");
        assertThat(audit(shop.id())).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("USER_ADDED");
            assertThat(a.after().path("mobile").asString("")).isEqualTo(mobile);
        });
    }

    @Test
    void personInTwoShops() {
        Shop other = newShop();
        Member there = addMember(other.id(), "GOLDSMITH");
        assertThat(add("Nagaraj", there.mobile(), "GOLDSMITH").status()).isEqualTo(201);
        Response opened = firstPin(setupToken(there.mobile()), "2580");
        assertThat(shopNames(opened)).containsExactlyInAnyOrder(shopName(shop.id()), shopName(other.id()));
    }

    @Test
    void numberInUse() {
        Member suma = addMember(shop.id(), "STAFF");
        Response again = add("Suma", suma.mobile(), "STAFF");
        refused(again, 409, "MOBILE_IN_USE");
        assertThat(again.json().path("params"))
                .isEqualTo(JSON.readTree("{\"active\":true,\"userId\":\"" + suma.id() + "\"}"));
        changed(suma.id(), "active", false);
        assertThat(add("Suma", suma.mobile(), "STAFF").json().path("params").path("active").asBoolean()).isFalse();
        refused(change(addMember(shop.id(), "STAFF").id(), "mobile", suma.mobile()), 409, "MOBILE_IN_USE");
        String fresh = newMobile();
        assertThat(atOnce(4, () -> add("Twice", fresh, "STAFF").status())).containsExactlyInAnyOrder(201, 409, 409, 409);
    }

    @Test
    void numberMoved() {
        Shop other = newShop();
        String oldNumber = newMobile();
        UUID person = fx.user(oldNumber);
        UUID here = fx.memberFor(shop.id(), person, "STAFF");
        fx.memberFor(other.id(), person, "STAFF");
        Phone phone = signIn(oldNumber, "2580");
        call("POST", "/api/v1/auth/select-shop", phone.token(), Map.of("membershipId", here));
        String newNumber = newMobile();

        changed(here, "mobile", newNumber);

        refused(me(phone.token()), 401, "SESSION_ENDED");
        assertThat(shopNames(enterPin(phone.phoneKey(), "2580"))).containsExactly(shopName(other.id()));
        Response opened = firstPin(setupToken(newNumber), "2580");
        assertThat(opened.json().path("chosenMembershipId").asString("")).isEqualTo(here.toString());
        assertThat(audit(shop.id())).singleElement().satisfies(a -> {
            assertThat(a.before().toString()).isEqualTo("{\"mobile\":\"" + oldNumber + "\"}");
            assertThat(a.after().toString()).isEqualTo("{\"mobile\":\"" + newNumber + "\"}");
        });
    }

    @Test
    void sameNumberIsNoChange() {
        Member suma = addMember(shop.id(), "STAFF");
        String typed = "0" + suma.mobile().substring(3, 8) + " " + suma.mobile().substring(8);
        changed(suma.id(), "mobile", typed, "name", "Suma R");
        assertThat(audit(shop.id())).singleElement()
                .satisfies(a -> assertThat(a.after().toString()).isEqualTo("{\"name\":\"Suma R\"}"));
        assertThat(me(suma.token()).status()).isEqualTo(200);
        changed(shop.ownerId(), "mobile", shop.ownerMobile(), "name", "Ramesh");
    }

    /** A typing mistake would give the shop to a stranger, so the platform administrator does this. */
    @Test
    void ownNumberRefused() {
        refused(change(shop.ownerId(), "mobile", newMobile()), 403, "NOT_ALLOWED");
        changed(addMember(shop.id(), "OWNER").id(), "mobile", newMobile());
    }

    @Test
    void deactivatedAndBack() {
        Member suma = addMember(shop.id(), "STAFF");
        changed(suma.id(), "active", false);
        refused(me(suma.token()), 401, "SESSION_ENDED");
        changed(suma.id(), "active", true);
        assertThat(me(suma.token()).status()).isEqualTo(200);
    }

    @Test
    void roleChanged() {
        Member suma = addMember(shop.id(), "STAFF");
        changed(suma.id(), "role", "OWNER");
        assertThat(call("GET", USERS, suma.token(), null).status()).isEqualTo(200);
        refused(change(suma.id(), "role", "PLATFORM_ADMIN"), 400, "FIELD_INVALID");
    }

    @Test
    void lastOwner() {
        Member second = addMember(shop.id(), "OWNER");
        changed(second.id(), "active", false);
        refused(change(shop.ownerId(), "active", false), 409, "LAST_OWNER");
        refused(change(shop.ownerId(), "role", "STAFF"), 409, "LAST_OWNER");
        changed(second.id(), "active", true);
        changed(shop.ownerId(), "role", "STAFF");
        refused(call("GET", USERS, shop.owner(), null), 403, "NOT_ALLOWED");
    }

    @Test
    void ownersRemoveEachOther() {
        for (int round = 0; round < 20; round++) {
            Shop s = newShop();
            Member second = addMember(s.id(), "OWNER");
            AtomicInteger turn = new AtomicInteger();
            atOnce(2, () -> turn.getAndIncrement() == 0
                    ? call("PATCH", USERS + "/" + second.id(), s.owner(), body(0, "active", false))
                    : call("PATCH", USERS + "/" + s.ownerId(), second.token(), body(0, "active", false)));
            assertThat(db.sql("select count(*) from membership where tenant_id = :t and role = 'OWNER' and active")
                    .param("t", s.id()).query(Integer.class).single()).as("round " + round).isEqualTo(1);
        }
    }

    @Test
    void signOut() {
        Shop other = newShop();
        String mobile = newMobile();
        UUID person = fx.user(mobile);
        UUID here = fx.memberFor(shop.id(), person, "STAFF");
        UUID there = fx.memberFor(other.id(), person, "STAFF");
        Phone phone = signIn(mobile, "2580");
        call("POST", "/api/v1/auth/select-shop", phone.token(), Map.of("membershipId", here));
        clock.advance(Duration.ofSeconds(31));

        assertThat(call("POST", USERS + "/" + here + "/sign-out", shop.owner(), null).status()).isEqualTo(204);

        refused(me(phone.token()), 401, "SESSION_ENDED");
        assertThat(shopNames(enterPin(phone.phoneKey(), "2580"))).containsExactly(shopName(other.id()));
        assertThat(me(tokenOf(there)).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(1));
        assertThat(shopNames(firstPin(setupToken(mobile), "2580"))).hasSize(2);
        assertThat(audit(shop.id())).extracting(Audited::action).containsExactly("USER_SIGNED_OUT");
        refused(call("POST", USERS + "/" + UUID.randomUUID() + "/sign-out", shop.owner(), null), 404, "NOT_FOUND");
    }

    @Test
    void oldVersionAndRoles() {
        Member suma = addMember(shop.id(), "STAFF");
        changed(suma.id(), "name", "Suma");
        refused(call("PATCH", USERS + "/" + suma.id(), shop.owner(), body(0, "name", "X")), 409, "VERSION_CHANGED");
        refused(call("GET", USERS, suma.token(), null), 403, "NOT_ALLOWED");
        Response bad = add(" ", "12345", "BOSS");
        assertThat(bad.json().path("fields"))
                .isEqualTo(JSON.readTree("{\"mobile\":\"INVALID\",\"name\":\"REQUIRED\",\"role\":\"INVALID\"}"));
    }
}
