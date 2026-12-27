package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OtpRequestTest extends HttpTest {

    private String member(String role) {
        String mobile = newMobile();
        fx.memberFor(fx.tenant(), fx.user(mobile), role);
        return mobile;
    }

    private String smsStatus(Response asked, String expected) throws InterruptedException {
        String status = "";
        for (int i = 0; i < 50 && !status.equals(expected); i++) {
            Thread.sleep(100);
            status = db.sql("select sms_status from otp_request where id = :id")
                    .param("id", UUID.fromString(asked.json().path("requestId").asString("")))
                    .query(String.class).single();
        }
        return status;
    }

    private static void assertWait(Response r, int seconds) {
        assertThat(r.status()).as(r.body()).isEqualTo(429);
        assertThat(r.code()).isEqualTo("TOO_MANY_REQUESTS");
        assertThat(r.json().path("params").path("retryAfterSeconds").asInt()).isEqualTo(seconds);
    }

    @Test
    void registeredNumberGetsSms() throws Exception {
        String mobile = member("GOLDSMITH");
        Response r = askOtp(mobile.substring(3)); // typed as ten digits
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(r.json().path("retryAfterSeconds").asInt()).isEqualTo(30);
        assertThat(sms.nextOtp(mobile)).matches("[0-9]{6}");
        assertThat(smsStatus(r, "SENT")).isEqualTo("SENT");
    }

    @Test
    void platformAdminGetsSms() {
        String mobile = newMobile();
        fx.user(mobile);
        db.sql("update app_user set is_platform_admin = true where mobile = :m").param("m", mobile).update();
        askOtp(mobile);
        assertThat(sms.nextOtp(mobile)).hasSize(6);
    }

    @Test
    void sameAnswerForEveryone() {
        String registered = member("STAFF");
        String unregistered = newMobile();
        String deactivated = member("STAFF");
        db.sql("update membership set active = false where app_user_id = (select id from app_user where mobile = :m)")
                .param("m", deactivated).update();
        String blocked = newMobile();
        UUID shop = fx.tenant();
        fx.memberFor(shop, fx.user(blocked), "STAFF");
        db.sql("update tenant set status = 'BLOCKED' where id = :id").param("id", shop).update();

        List<Object> answers = new ArrayList<>();
        for (String mobile : List.of(unregistered, deactivated, blocked, registered)) {
            Response r = askOtp(mobile);
            answers.add(List.of(r.status(), new TreeSet<>(r.json().propertyNames()), new TreeSet<>(r.headers().map().keySet()),
                    r.json().path("retryAfterSeconds").asInt()));
        }
        assertThat(answers).allMatch(a -> a.equals(answers.getFirst()));
        sms.nextOtp(registered);
        assertThat(List.of(sms.count(unregistered), sms.count(deactivated), sms.count(blocked))).containsOnly(0);
    }

    @Test
    void senderFailureDoesNotShow() throws Exception {
        String mobile = member("OWNER");
        sms.failNext();
        Response failed = askOtp(mobile);
        assertThat(failed.status()).isEqualTo(200);
        assertThat(smsStatus(failed, "FAILED")).isEqualTo("FAILED");

        clock.advance(Duration.ofSeconds(30));
        CountDownLatch release = sms.blockNext();
        long start = System.nanoTime();
        Response hanging = askOtp(mobile);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(hanging.status()).isEqualTo(200);
        assertThat(hanging.json().propertyNames()).containsExactlyInAnyOrderElementsOf(failed.json().propertyNames());
        release.countDown();
        sms.nextOtp(mobile);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void limitsOfOneNumber(boolean registered) {
        String mobile = registered ? member("OWNER") : newMobile();
        assertThat(askOtp(mobile).status()).isEqualTo(200);
        clock.advance(Duration.ofSeconds(29));
        assertWait(askOtp(mobile), 1);
        clock.advance(Duration.ofSeconds(1));
        for (int i = 2; i <= 5; i++) {
            assertThat(askOtp(mobile).status()).as("number " + i).isEqualTo(200);
            clock.advance(Duration.ofSeconds(30));
        }
        // The first was 150 seconds ago, so an hour is over in 3,450.
        assertWait(askOtp(mobile), 3450);
        clock.advance(Duration.ofSeconds(3450));
        assertThat(askOtp(mobile).status()).isEqualTo(200);
    }

    @Test
    void limitOfOneInstallation() {
        String install = UUID.randomUUID().toString();
        for (int i = 1; i <= 11; i++) {
            Response r = call("POST", "/api/v1/auth/otp/request", null,
                    Map.of("mobile", newMobile(), "installId", install));
            if (i <= 10) {
                assertThat(r.status()).isEqualTo(200);
            } else {
                assertWait(r, 3600);
            }
        }
    }

    @Test
    void limitOfOneAddressCannotBeAvoidedWithAHeader() {
        Response first = askOtp(newMobile());
        // 98 more from the address the server saw.
        db.sql("""
                insert into otp_request (mobile, install_id, ip, created_at, expires_at)
                select 'seed' || n, 'seed' || n, o.ip, o.created_at, o.expires_at
                from otp_request o, generate_series(1, 98) n where o.id = :id
                """).param("id", UUID.fromString(first.json().path("requestId").asString(""))).update();
        assertThat(askOtp(newMobile()).status()).isEqualTo(200);
        String body = JSON.writeValueAsString(Map.of("mobile", newMobile(), "installId", "another"));
        assertWait(send("POST", "/api/v1/auth/otp/request", null, body, Map.of("X-Forwarded-For", "203.0.113.9")), 3600);
    }

    @Test
    void twoAtOnce() throws Exception {
        String mobile = member("OWNER");
        List<Integer> statuses = atOnce(2, () -> askOtp(mobile).status());
        assertThat(statuses).containsExactlyInAnyOrder(200, 429);
        sms.nextOtp(mobile);
        Thread.sleep(300);
        assertThat(sms.count(mobile)).isEqualTo(1);
    }

    @Test
    void platformLimitCountsOnlyRegisteredRequests() {
        seedRequests(5000, false);
        seedRequests(1999, true);
        String mobile = member("OWNER");
        assertThat(askOtp(mobile).status()).isEqualTo(200); // the 2,000th
        sms.nextOtp(mobile);
        for (String next : List.of(member("OWNER"), newMobile())) {
            Response r = askOtp(next);
            assertThat(r.status()).isEqualTo(503);
            assertThat(r.code()).isEqualTo("SMS_UNAVAILABLE");
        }
    }

    private void seedRequests(int n, boolean registered) {
        db.sql("""
                insert into otp_request (mobile, install_id, otp_hash, created_at, expires_at)
                select 'seed' || n, 'seed' || n, case when :reg then '\\x01'::bytea end, :at, :at
                from generate_series(1, :n) n
                """).param("reg", registered).param("n", n).param("at", clock.instant().atOffset(ZoneOffset.UTC)).update();
    }

    @Test
    void unusableInputIsNamed() {
        Response r = askOtp("12345");
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().path("fields").has("mobile")).isTrue();
        Response noInstall = call("POST", "/api/v1/auth/otp/request", null, Map.of("mobile", newMobile(), "installId", " "));
        assertThat(noInstall.json().path("fields").has("installId")).isTrue();
    }
}
