package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SessionTest extends HttpTest {

    private String mobile;
    private UUID user;
    private UUID shopA;
    private UUID inA;
    private UUID shopB;
    private UUID inB;

    @BeforeEach
    void twoShops() {
        mobile = newMobile();
        user = fx.user(mobile);
        shopA = fx.tenant();
        inA = fx.memberFor(shopA, user, "OWNER");
        shopB = fx.tenant();
        inB = fx.memberFor(shopB, user, "STAFF");
    }

    private Response choose(String token, UUID membership) {
        return call("POST", "/api/v1/auth/select-shop", token, Map.of("membershipId", membership));
    }

    /** Signs in on a new phone and opens shop A. */
    private Phone inShopA() {
        clock.advance(Duration.ofSeconds(30));
        Phone phone = signIn(mobile, "2580");
        assertThat(choose(phone.token(), inA).status()).isEqualTo(200);
        return phone;
    }

    private static List<String> shops(Response opened) {
        List<String> ids = new ArrayList<>();
        opened.json().path("shops").forEach(s -> ids.add(s.path("membershipId").asString("")));
        return ids;
    }

    private void block(UUID shop) {
        db.sql("update tenant set status = 'BLOCKED' where id = :id").param("id", shop).update();
    }

    @Test
    void choosingAShopGivesItsRole() {
        String token = signIn(mobile, "2580").token();
        Response a = choose(token, inA);
        assertThat(a.status()).as(a.body()).isEqualTo(200);
        assertThat(a.json().path("role").asString("")).isEqualTo("OWNER");
        assertThat(a.json().path("allowedActions").toString()).contains("MANAGE_SHOP");
        choose(token, inB);
        assertThat(me(token).json().path("role").asString("")).isEqualTo("STAFF");
        assertThat(me(token).json().path("shop").path("id").asString("")).isEqualTo(shopB.toString());
    }

    @Test
    void deactivatedOnTwoPhones() {
        Phone one = inShopA();
        Phone two = inShopA();
        db.sql("update membership set active = false where id = :id").param("id", inA).update();
        refused(me(one.token()), 401, "SESSION_ENDED");
        refused(me(two.token()), 401, "SESSION_ENDED");
        Response again = enterPin(one.phoneKey(), "2580");
        assertThat(shops(again)).containsExactly(inB.toString());
        assertThat(me(again.json().path("token").asString("")).json().path("role").asString("")).isEqualTo("STAFF");
    }

    @Test
    void signedOutByOwner() {
        Phone one = inShopA();
        Phone two = inShopA();
        clock.advance(Duration.ofSeconds(1));
        db.sql("update membership set signed_out_at = :at where id = :id")
                .param("at", clock.instant().atOffset(ZoneOffset.UTC)).param("id", inA).update();
        refused(me(one.token()), 401, "SESSION_ENDED");
        refused(me(two.token()), 401, "SESSION_ENDED");
        Response pinOnly = enterPin(one.phoneKey(), "2580");
        assertThat(shops(pinOnly)).containsExactly(inB.toString());
        refused(choose(pinOnly.json().path("token").asString(""), inA), 404, "NOT_FOUND");
        assertThat(me(inShopA().token()).status()).isEqualTo(200); // after a new OTP
    }

    @Test
    void membershipMovedToAnotherPerson() {
        Phone phone = inShopA();
        db.sql("update membership set app_user_id = :u where id = :id").param("u", fx.user()).param("id", inA).update();
        refused(me(phone.token()), 401, "SESSION_ENDED");
    }

    @Test
    void blockedShop() {
        Phone phone = inShopA();
        block(shopA);
        refused(me(phone.token()), 403, "SHOP_BLOCKED");
        Response opened = enterPin(phone.phoneKey(), "2580");
        assertThat(shops(opened)).containsExactlyInAnyOrder(inA.toString(), inB.toString());
        refused(choose(opened.json().path("token").asString(""), inA), 403, "SHOP_BLOCKED");
        block(shopB);
        refused(enterPin(phone.phoneKey(), "2580"), 403, "SHOP_BLOCKED");
    }

    /** Plan rows cannot be changed, so a wrong end date is corrected by recording another. */
    @Test
    void planEndIsTheOneRecordedLast() {
        UUID plan = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price) values (:id, :n, 1)").param("id", plan).param("n", "P " + plan).update();
        for (String[] row : new String[][] {{"2036-01-01", "2027-01-01T10:00:00Z"}, {"2027-12-31", "2027-01-02T10:00:00Z"}}) {
            db.sql("""
                    insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by, recorded_at)
                    values (:t, :p, date '2027-01-01', cast(:end as date), :u, cast(:at as timestamptz))
                    """).param("t", shopA).param("p", plan).param("end", row[0]).param("u", user).param("at", row[1]).update();
        }
        assertThat(me(inShopA().token()).json().path("planEndsOn").asString("")).isEqualTo("2027-12-31");
    }

    @Test
    void noShopLeft() {
        Phone phone = inShopA();
        db.sql("update membership set active = false where app_user_id = :u").param("u", user).update();
        refused(enterPin(phone.phoneKey(), "2580"), 401, "OTP_NEEDED");
    }

    @Test
    void cannotChooseWhatIsNotTheirs() {
        String token = signIn(mobile, "2580").token();
        UUID other = fx.memberFor(shopA, fx.user(), "STAFF");
        refused(choose(token, other), 404, "NOT_FOUND");
        refused(call("POST", "/api/v1/auth/select-shop", token, Map.of("platform", true)), 403, "NOT_ALLOWED");
        refused(call("POST", "/api/v1/auth/select-shop", token, Map.of()), 400, "FIELD_INVALID");
        refused(call("POST", "/api/v1/auth/select-shop", token, Map.of("platform", true, "membershipId", inA)),
                400, "FIELD_INVALID");
    }

    @Test
    void administratorWithAShopChooses() {
        db.sql("update app_user set is_platform_admin = true where id = :u").param("u", user).update();
        String token = signIn(mobile, "2580").token();
        assertThat(me(token).json().path("role").isNull()).isTrue();
        Response platform = call("POST", "/api/v1/auth/select-shop", token, Map.of("platform", true));
        assertThat(platform.json().path("role").asString("")).isEqualTo("PLATFORM_ADMIN");
        assertThat(platform.json().path("allowedActions").toString()).isEqualTo("[\"MANAGE_PLATFORM\"]");
        db.sql("update app_user set is_platform_admin = false where id = :u").param("u", user).update();
        refused(me(token), 401, "SESSION_ENDED");
    }

    @Test
    void refreshSwapsTheToken() {
        Phone phone = inShopA();
        Response r = call("POST", "/api/v1/auth/refresh", phone.token(), null);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        refused(me(phone.token()), 401, "SESSION_ENDED");
        assertThat(me(r.json().path("token").asString("")).json().path("role").asString("")).isEqualTo("OWNER");
        // The reply was lost and the app has only the old token: the PIN still opens it.
        assertThat(enterPin(phone.phoneKey(), "2580").status()).isEqualTo(200);
    }

    @Test
    void tokenEndsAtSixtyMinutes() {
        String token = inShopA().token();
        for (int i = 0; i < 4; i++) {
            clock.advance(Duration.ofMinutes(14));
            assertThat(me(token).status()).isEqualTo(200);
        }
        clock.advance(Duration.ofSeconds(239));
        assertThat(me(token).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(1));
        refused(me(token), 401, "SESSION_ENDED");
    }

    @Test
    void idleEndsAtFifteenMinutes() {
        String token = inShopA().token();
        clock.advance(Duration.ofSeconds(899));
        assertThat(me(token).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(900));
        refused(me(token), 401, "SESSION_ENDED");
    }

    @Test
    void sessionEndsAtTwelveHours() {
        String token = inShopA().token();
        for (int i = 0; i < 51; i++) {
            clock.advance(Duration.ofMinutes(14));
            token = call("POST", "/api/v1/auth/refresh", token, null).json().path("token").asString("");
        }
        clock.advance(Duration.ofSeconds(359)); // 11 h 59 min 59 s
        assertThat(me(token).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(1));
        refused(me(token), 401, "SESSION_ENDED");
    }

    @Test
    void logoutKeepsOrRemovesThePhone() {
        Phone phone = inShopA();
        assertThat(call("POST", "/api/v1/auth/logout", phone.token(), Map.of("removePhone", false)).status()).isEqualTo(204);
        refused(me(phone.token()), 401, "SESSION_ENDED");
        Response back = enterPin(phone.phoneKey(), "2580");
        assertThat(back.status()).isEqualTo(200);
        call("POST", "/api/v1/auth/logout", back.json().path("token").asString(""), Map.of("removePhone", true));
        refused(enterPin(phone.phoneKey(), "2580"), 401, "OTP_NEEDED");
    }

    @Test
    void allowedActions() {
        String owner = inShopA().token();
        assertThat(actions(owner)).containsExactlyInAnyOrder("CREATE_WORK", "ENTER_RATES", "RECORD_PAYMENTS",
                "ISSUE_BILLS", "UPDATE_PROGRESS", "VIEW_PRICES", "GIVE_DISCOUNT", "CHANGE_CHARGES", "APPROVE",
                "CHANGE_OLD_GOLD_RATE", "MANAGE_SHOP", "VIEW_REPORTS");
        assertThat(actions(signIn(newMember("GOLDSMITH"), "2580").token())).containsExactly("UPDATE_PROGRESS");

        String staff = owner;
        choose(staff, inB);
        List<String> always = List.of("CREATE_WORK", "RECORD_PAYMENTS", "ISSUE_BILLS", "UPDATE_PROGRESS", "VIEW_PRICES");
        assertThat(actions(staff)).as("shop not set up").containsExactlyInAnyOrderElementsOf(always);
        db.sql("""
                insert into shop_settings (tenant_id, legal_name, address, state_code, phone, bill_prefix)
                values (:t, 'Shop', 'Addr', '29', '080', 'SLJ')
                """).param("t", shopB).update();
        assertThat(actions(staff)).as("all off").containsExactlyInAnyOrderElementsOf(always);
        Map.of("staff_discount_limit = 0.01", "GIVE_DISCOUNT", "staff_can_enter_rates = true", "ENTER_RATES",
                "staff_can_view_reports = true", "VIEW_REPORTS", "staff_can_change_charges = true", "CHANGE_CHARGES")
                .forEach((setting, action) -> {
                    db.sql("""
                            update shop_settings set staff_discount_limit = 0, staff_can_enter_rates = false,
                                staff_can_view_reports = false, staff_can_change_charges = false where tenant_id = :t
                            """).param("t", shopB).update();
                    db.sql("update shop_settings set " + setting + " where tenant_id = :t").param("t", shopB).update();
                    List<String> expected = new ArrayList<>(always);
                    expected.add(action);
                    assertThat(actions(staff)).as(setting).containsExactlyInAnyOrderElementsOf(expected);
                });
    }

    private List<String> actions(String token) {
        List<String> out = new ArrayList<>();
        me(token).json().path("allowedActions").forEach(a -> out.add(a.asString("")));
        return out;
    }
}
