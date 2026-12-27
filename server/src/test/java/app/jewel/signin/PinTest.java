package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PinTest extends HttpTest {

    private String mobile;
    private Phone phone;

    @BeforeEach
    void person() {
        mobile = newMember("STAFF");
        phone = signIn(mobile, "2580");
    }

    private static void refused(Response r, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(r.code()).isEqualTo(code);
    }

    private Response change(String token, String current, String next) {
        return call("POST", "/api/v1/auth/pin", token, Map.of("currentPin", current, "newPin", next));
    }

    @Test
    void pinAloneOpensTheApp() {
        Response r = enterPin(phone.phoneKey(), "2580");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(r.json().path("phoneKey").isNull()).isTrue();
        assertThat(r.json().path("shops").size()).isEqualTo(1);
        assertThat(me(r.json().path("token").asString("")).json().path("role").asString("")).isEqualTo("STAFF");
        assertThat(sms.count(mobile)).isEqualTo(1);
    }

    @Test
    void wrongPinCountsDownThenLocks() {
        for (int left = 4; left >= 1; left--) {
            Response r = enterPin(phone.phoneKey(), "1357");
            refused(r, "PIN_WRONG");
            assertThat(r.json().path("params").path("triesLeft").asInt()).isEqualTo(left);
        }
        refused(enterPin(phone.phoneKey(), "1357"), "PIN_LOCKED");
        refused(enterPin(phone.phoneKey(), "2580"), "OTP_NEEDED");
        clock.advance(Duration.ofSeconds(30));
        Phone again = signIn(mobile, "1357");
        assertThat(enterPin(again.phoneKey(), "1357").status()).isEqualTo(200);
    }

    @Test
    void lockEndsOpenSessionsOfThatPhoneOnly() {
        clock.advance(Duration.ofSeconds(30));
        Phone other = signIn(mobile, "1357");
        for (int i = 0; i < 5; i++) {
            enterPin(phone.phoneKey(), "9753");
        }
        refused(me(phone.token()), "SESSION_ENDED");
        assertThat(me(other.token()).status()).isEqualTo(200);
        assertThat(enterPin(other.phoneKey(), "1357").status()).isEqualTo(200);
    }

    @Test
    void rightPinResetsTheCount() {
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                refused(enterPin(phone.phoneKey(), "1357"), "PIN_WRONG");
            }
            assertThat(enterPin(phone.phoneKey(), "2580").status()).isEqualTo(200);
        }
    }

    @Test
    void pinOfAnotherPhone() {
        clock.advance(Duration.ofSeconds(30));
        Phone other = signIn(mobile, "1357");
        refused(enterPin(other.phoneKey(), "2580"), "PIN_WRONG");
        refused(enterPin("unknown", "2580"), "OTP_NEEDED");
    }

    @Test
    void twentyWrongAtOnceThenRight() {
        List<String> codes = atOnce(20, () -> enterPin(phone.phoneKey(), "1357").code());
        // Only a counted try is compared, and only a compared one can be PIN_WRONG or PIN_LOCKED.
        assertThat(Collections.frequency(codes, "PIN_WRONG")).isEqualTo(4);
        assertThat(Collections.frequency(codes, "PIN_LOCKED")).isEqualTo(1);
        assertThat(Collections.frequency(codes, "OTP_NEEDED")).isEqualTo(15);
        refused(enterPin(phone.phoneKey(), "2580"), "OTP_NEEDED");
    }

    @Test
    void thirtyDaysUnused() {
        clock.advance(Duration.ofDays(29));
        assertThat(enterPin(phone.phoneKey(), "2580").status()).isEqualTo(200);
        clock.advance(Duration.ofDays(30));
        refused(enterPin(phone.phoneKey(), "2580"), "OTP_NEEDED");
    }

    @Test
    void changePin() {
        Response easy = change(phone.token(), "2580", "1111");
        assertThat(easy.code()).isEqualTo("PIN_TOO_EASY");
        assertThat(change(phone.token(), "2580", "1357").status()).isEqualTo(204);
        refused(enterPin(phone.phoneKey(), "2580"), "PIN_WRONG");
        assertThat(enterPin(phone.phoneKey(), "1357").status()).isEqualTo(200);
    }

    @Test
    void aWrongCurrentPinCountsToo() {
        for (int i = 0; i < 3; i++) {
            refused(change(phone.token(), "9753", "1357"), "PIN_WRONG");
        }
        refused(enterPin(phone.phoneKey(), "9753"), "PIN_WRONG");
        refused(change(phone.token(), "9753", "1357"), "PIN_LOCKED");
        refused(me(phone.token()), "SESSION_ENDED");
    }

    @Test
    void changeNeedsASession() {
        refused(change(null, "2580", "1357"), "SESSION_ENDED");
        refused(change("an-old-token", "2580", "1357"), "SESSION_ENDED");
    }

    @Test
    void firstPinIgnoresAnOldToken() {
        clock.advance(Duration.ofSeconds(30));
        Response r = call("POST", "/api/v1/auth/pin", "an-old-token",
                Map.of("setupToken", setupToken(mobile), "pin", "1357", "platform", "IOS"));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    @Test
    void oneFormOrTheOther() {
        for (Map<String, String> body : List.of(Map.<String, String>of(),
                Map.of("setupToken", "x", "pin", "2580", "platform", "IOS", "currentPin", "2580", "newPin", "1357"),
                Map.of("currentPin", "2580"), Map.of("setupToken", "x", "pin", "2580"))) {
            Response r = call("POST", "/api/v1/auth/pin", phone.token(), body);
            assertThat(r.status()).as(r.body()).isEqualTo(400);
            assertThat(r.code()).isEqualTo("FIELD_INVALID");
            assertThat(r.json().path("fields").isEmpty()).isFalse();
        }
    }
}
