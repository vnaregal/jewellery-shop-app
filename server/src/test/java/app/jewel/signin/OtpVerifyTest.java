package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OtpVerifyTest extends HttpTest {

    private String mobile;

    @BeforeEach
    void person() {
        mobile = newMobile();
        fx.memberFor(fx.tenant(), fx.user(mobile), "STAFF");
    }

    private String ask(String number) {
        return askOtp(number).json().path("requestId").asString("");
    }

    private static String wrong(String otp) {
        return otp.equals("000000") ? "000001" : "000000";
    }

    private static void refused(Response r, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(r.code()).isEqualTo(code);
    }

    @Test
    void rightOtpGivesSetupToken() {
        String token = setupToken(mobile);
        assertThat(token).hasSize(43);
        assertThat(db.sql("select count(*) from otp_request where encode(setup_token_hash, 'escape') like :t")
                .param("t", "%" + token + "%").query(Integer.class).single()).isZero();
    }

    @Test
    void wrongThenRightOtp() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        refused(verifyOtp(id, wrong(otp)), "OTP_WRONG");
        assertThat(verifyOtp(id, otp).status()).isEqualTo(200);
    }

    @Test
    void usedAndUnknown() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        assertThat(verifyOtp(id, otp).status()).isEqualTo(200);
        refused(verifyOtp(id, otp), "OTP_EXPIRED");
        refused(verifyOtp(UUID.randomUUID().toString(), otp), "OTP_EXPIRED");
    }

    @Test
    void expiresAtFiveMinutes() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        clock.advance(Duration.ofSeconds(299));
        assertThat(verifyOtp(id, otp).status()).isEqualTo(200);

        String second = ask(mobile);
        String secondOtp = sms.nextOtp(mobile);
        clock.advance(Duration.ofSeconds(300));
        refused(verifyOtp(second, secondOtp), "OTP_EXPIRED");
    }

    @Test
    void sixthTryRefusedEvenIfRight() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        for (int i = 0; i < 5; i++) {
            refused(verifyOtp(id, wrong(otp)), "OTP_WRONG");
        }
        refused(verifyOtp(id, otp), "OTP_EXPIRED");
    }

    @Test
    void unregisteredLooksTheSame() {
        String id = ask(newMobile());
        for (int i = 0; i < 5; i++) {
            refused(verifyOtp(id, "00000" + i), "OTP_WRONG");
        }
        refused(verifyOtp(id, "000005"), "OTP_EXPIRED");
    }

    @Test
    void twentyAtOnce() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        List<String> codes = atOnce(20, () -> verifyOtp(id, wrong(otp)).code());
        assertThat(Collections.frequency(codes, "OTP_WRONG")).isEqualTo(5);
        assertThat(Collections.frequency(codes, "OTP_EXPIRED")).isEqualTo(15);
        assertThat(db.sql("select tries from otp_request where id = :id").param("id", UUID.fromString(id))
                .query(Integer.class).single()).isEqualTo(5);
    }

    @Test
    void rightOtpTwiceAtOnceWorksOnce() {
        String id = ask(mobile);
        String otp = sms.nextOtp(mobile);
        assertThat(atOnce(2, () -> verifyOtp(id, otp).status())).containsExactlyInAnyOrder(200, 401);
    }

    @Test
    void codeMustBeSixDigits() {
        Response r = verifyOtp(UUID.randomUUID().toString(), "12345");
        assertThat(r.code()).isEqualTo("FIELD_INVALID");
        assertThat(r.json().path("fields").has("otp")).isTrue();
        assertThat(verifyOtp("not-an-id", "123456").json().path("fields").has("requestId")).isTrue();
    }
}
