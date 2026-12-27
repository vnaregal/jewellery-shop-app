package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What a caller without an account can cost the server. */
class AbuseTest extends HttpTest {

    private static final long LIMITS_LOCK = 0x4A45574F5450L;

    @ParameterizedTest
    @CsvSource({"/api/v1/auth/otp/request, mobile", "/api/v1/auth/pin, setupToken", "/api/v1/auth/pin/verify, phoneKey"})
    void aHugeBodyIsRefused(String path, String field) {
        Response r = call("POST", path, null, Map.of(field, "9".repeat(20_000)));
        assertThat(r.status()).as(r.body()).isEqualTo(413);
        assertThat(r.code()).isEqualTo("FIELD_INVALID");
    }

    @Test
    void aHugeBodyOfUnknownLengthIsRefused() throws Exception {
        byte[] body = ("{\"mobile\":\"" + "9".repeat(20_000) + "\"}").getBytes(StandardCharsets.UTF_8);
        HttpRequest r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/otp/request"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            assertThat(http.send(r, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(413);
        }
    }

    @ParameterizedTest
    @CsvSource({"/api/v1/auth/otp/request, mobile", "/api/v1/auth/pin, setupToken", "/api/v1/auth/pin/verify, phoneKey"})
    void aLongFieldIsNamed(String path, String field) {
        Map<String, String> body = new HashMap<>(Map.of("mobile", newMobile(), "installId", "i", "pin", "2580",
                "platform", "IOS"));
        body.put(field, "9".repeat(2_000));
        Response r = call("POST", path, null, body);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().path("fields").has(field)).as(r.body()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "\n", "\u007f"})
    void controlCharactersAreRefused(String bad) {
        Response install = call("POST", "/api/v1/auth/otp/request", null,
                Map.of("mobile", newMobile(), "installId", "a" + bad + "b"));
        assertThat(install.status()).as(install.body()).isEqualTo(400);
        assertThat(install.json().path("fields").has("installId")).isTrue();
        Response model = call("POST", "/api/v1/auth/pin", null, Map.of("setupToken", setupToken(newMember("STAFF")),
                "pin", "2580", "platform", "IOS", "model", "a" + bad + "b"));
        assertThat(model.status()).as(model.body()).isEqualTo(400);
        assertThat(model.json().path("fields").has("model")).isTrue();
    }

    private int logRows() {
        return db.sql("select count(*) from sign_in_log").query(Integer.class).single();
    }

    @Test
    void guessedRequestIdsDoNotFillTheLog() {
        int before = logRows();
        for (int i = 0; i < 5; i++) {
            assertThat(verifyOtp(UUID.randomUUID().toString(), "123456").code()).isEqualTo("OTP_EXPIRED");
        }
        assertThat(logRows()).isEqualTo(before);
    }

    @Test
    void anOldRequestIdIsLoggedOnce() {
        String id = askOtp(newMobile()).json().path("requestId").asString("");
        clock.advance(Duration.ofMinutes(5));
        int before = logRows();
        for (int i = 0; i < 5; i++) {
            assertThat(verifyOtp(id, "123456").code()).isEqualTo("OTP_EXPIRED");
        }
        assertThat(logRows()).isEqualTo(before + 1);
    }

    @Test
    void aRequestOverALimitDoesNotWaitForTheLock() {
        String mobile = newMobile();
        assertThat(askOtp(mobile).status()).isEqualTo(200);
        int status = new PlainTx(TestDb.get().app()).run(c -> {
            c.sql("select pg_advisory_xact_lock(:k)").param("k", LIMITS_LOCK).query().singleRow();
            return askOtp(mobile).status();
        });
        assertThat(status).isEqualTo(429);
    }
}
