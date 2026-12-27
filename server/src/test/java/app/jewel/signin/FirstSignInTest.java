package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FirstSignInTest extends HttpTest {

    private int phonesOf(String mobile) {
        return db.sql("select count(*) from device d join app_user u on u.id = d.app_user_id where u.mobile = :m")
                .param("m", mobile).query(Integer.class).single();
    }

    @Test
    void firstSignInOpensTheOnlyShop() {
        String mobile = newMobile();
        UUID shop = fx.tenant();
        UUID membership = fx.memberFor(shop, fx.user(mobile), "STAFF");
        Response opened = firstPin(setupToken(mobile), "2580");
        assertThat(opened.status()).as(opened.body()).isEqualTo(200);
        assertThat(opened.json().path("chosenMembershipId").asString("")).isEqualTo(membership.toString());
        assertThat(opened.json().path("shops").size()).isEqualTo(1);
        assertThat(opened.json().path("platform").asBoolean()).isFalse();

        String token = opened.json().path("token").asString("");
        String phoneKey = opened.json().path("phoneKey").asString("");
        Response me = me(token);
        assertThat(me.status()).as(me.body()).isEqualTo(200);
        assertThat(me.json().path("role").asString("")).isEqualTo("STAFF");
        assertThat(me.json().path("name").asString("")).startsWith("STAFF");
        assertThat(me.json().path("shop").path("id").asString("")).isEqualTo(shop.toString());
        assertThat(me.json().path("shop").path("name").asString("")).isEqualTo("Shop " + shop);

        String stored = db.sql("""
                select string_agg(d::text || s::text, ' ') from device d join session s on s.device_id = d.id
                """).query(String.class).single();
        for (String secret : new String[] {token, phoneKey}) {
            assertThat(stored).doesNotContain(secret)
                    .doesNotContain(HexFormat.of().formatHex(secret.getBytes(StandardCharsets.UTF_8)));
        }
        assertThat(db.sql("select pin_hash from device where app_user_id = (select id from app_user where mobile = :m)")
                .param("m", mobile).query(String.class).single()).startsWith("k1$$argon2id$");
    }

    @Test
    void planEndIsShown() {
        String mobile = newMobile();
        UUID shop = fx.tenant();
        fx.memberFor(shop, fx.user(mobile), "OWNER");
        db.sql("""
                with p as (insert into plan (name, monthly_price) values ('Plan ' || :t, 1000) returning id)
                insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by)
                select cast(:t as uuid), p.id, date '2026-04-01', date '2027-03-31', cast(:t as uuid) from p
                """).param("t", shop.toString()).update();
        assertThat(me(signIn(mobile, "2580").token()).json().path("planEndsOn").asString("")).isEqualTo("2027-03-31");
    }

    @Test
    void easyPinRefusedWithoutUsingUpTheToken() {
        String setup = setupToken(newMember("OWNER"));
        Response easy = firstPin(setup, "1234");
        assertThat(easy.status()).isEqualTo(400);
        assertThat(easy.code()).isEqualTo("PIN_TOO_EASY");
        assertThat(firstPin(setup, "2580").status()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"258", "25801", "25a0", "", "२५८०"})
    void notFourDigits(String pin) {
        Response r = firstPin("any", pin);
        assertThat(r.code()).isEqualTo("FIELD_INVALID");
        assertThat(r.json().path("fields").has("pin")).isTrue();
    }

    @Test
    void setupTokenWorksOnce() {
        String mobile = newMember("OWNER");
        String setup = setupToken(mobile);
        assertThat(atOnce(2, () -> firstPin(setup, "2580").status())).containsExactlyInAnyOrder(200, 401);
        Response again = firstPin(setup, "2580");
        assertThat(again.status()).isEqualTo(401);
        assertThat(again.code()).isEqualTo("OTP_EXPIRED");
        assertThat(phonesOf(mobile)).isEqualTo(1);
    }

    @Test
    void setupTokenExpiresAtTenMinutes() {
        String inTime = setupToken(newMember("OWNER"));
        clock.advance(Duration.ofSeconds(599));
        assertThat(firstPin(inTime, "2580").status()).isEqualTo(200);
        String mobile = newMember("OWNER");
        String late = setupToken(mobile);
        clock.advance(Duration.ofSeconds(600));
        assertThat(firstPin(late, "2580").code()).isEqualTo("OTP_EXPIRED");
        assertThat(phonesOf(mobile)).isZero();
    }

    @Test
    void twoShopsNothingChosen() {
        String mobile = newMobile();
        UUID user = fx.user(mobile);
        fx.memberFor(fx.tenant(), user, "OWNER");
        fx.memberFor(fx.tenant(), user, "GOLDSMITH");
        Response opened = firstPin(setupToken(mobile), "2580");
        assertThat(opened.json().path("shops").size()).isEqualTo(2);
        assertThat(opened.json().path("chosenMembershipId").isNull()).isTrue();
        String token = opened.json().path("token").asString("");
        Response me = me(token);
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.json().path("shop").isNull()).isTrue();
        assertThat(me.json().path("role").isNull()).isTrue();
        Response work = call("GET", "/api/v1/probe/owner", token, null);
        assertThat(work.status()).isEqualTo(403);
        assertThat(work.code()).isEqualTo("NOT_ALLOWED");
    }

    @Test
    void administratorChosenAutomatically() {
        Response opened = firstPin(setupToken(newAdministrator()), "2580");
        assertThat(opened.json().path("platform").asBoolean()).isTrue();
        assertThat(me(opened.json().path("token").asString("")).json().path("role").asString("")).isEqualTo("PLATFORM_ADMIN");
    }

    @Test
    void aTokenOnAnOpenCallIsIgnored() {
        String body = JSON.writeValueAsString(Map.of("mobile", newMobile(), "installId", "i" + newMobile()));
        assertThat(send("POST", "/api/v1/auth/otp/request", "an-old-token", body, Map.of()).status()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/app-info", "an-old-token", null, Map.of()).status()).isEqualTo(200);
    }

    @Test
    void unknownTokenIsRefused() {
        assertThat(me("an-old-token").code()).isEqualTo("SESSION_ENDED");
        assertThat(send("GET", "/api/v1/me", null, null, Map.of("Authorization", "Basic abc")).status()).isEqualTo(401);
    }

    @Test
    void rateLimitOfOneSession() {
        String busy = signIn(newMember("STAFF"), "2580").token();
        String other = signIn(newMember("STAFF"), "2580").token();
        for (int i = 0; i < 120; i++) {
            assertThat(me(busy).status()).isEqualTo(200);
        }
        clock.advance(Duration.ofSeconds(20));
        Response over = me(busy);
        assertThat(over.status()).isEqualTo(429);
        assertThat(over.code()).isEqualTo("TOO_MANY_REQUESTS");
        assertThat(over.json().path("params").path("retryAfterSeconds").asInt()).isEqualTo(40);
        assertThat(me(other).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(40));
        assertThat(me(busy).status()).isEqualTo(200);
    }

    @Test
    void roleRule() {
        Response staff = call("GET", "/api/v1/probe/owner", signIn(newMember("STAFF"), "2580").token(), null);
        assertThat(staff.status()).isEqualTo(403);
        assertThat(staff.code()).isEqualTo("NOT_ALLOWED");
        Response owner = call("GET", "/api/v1/probe/owner", signIn(newMember("OWNER"), "2580").token(), null);
        assertThat(owner.status()).as(owner.body()).isEqualTo(200);
    }
}
