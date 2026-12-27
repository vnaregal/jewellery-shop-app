package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.simple.JdbcClient;

class SignInLimitsTest extends HttpTest {

    private final PlainTx tx = new PlainTx(TestDb.get().app());

    private static SignInLimits with(Map<String, String> settings) {
        return new Binder(new MapConfigurationPropertySource(settings)).bindOrCreate("jewel.sign-in", SignInLimits.class);
    }

    @Test
    void withoutSettingsTheValuesOfTheDesignApply() {
        assertThat(with(Map.of())).isEqualTo(new SignInLimits(Duration.ofMinutes(5), 5, Duration.ofMinutes(10), 2000,
                5, Duration.ofDays(30), Duration.ofMinutes(15), Duration.ofMinutes(60), Duration.ofHours(12)));
    }

    @ParameterizedTest
    @CsvSource({"otp-tries, 0", "sms-per-day, -1", "session-idle, 0m", "otp-life, -5m"})
    void anImpossibleValueStopsTheServer(String setting, String value) {
        assertThatThrownBy(() -> with(Map.of("jewel.sign-in." + setting, value)))
                .hasStackTraceContaining("jewel.sign-in");
    }

    @Test
    void smsPerDayIsObeyed() throws Exception {
        String mobile = newMember("OWNER");
        askOtp(mobile);
        sms.nextOtp(mobile);
        OtpRequests strict = new OtpRequests(clock, with(Map.of("jewel.sign-in.sms-per-day", "1")));
        InetAddress ip = InetAddress.ofLiteral("203.0.113.1");
        assertThatThrownBy(() -> tx.run(c -> {
            strict.checkLimits(c, newMobile(), "x", ip);
            return null;
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("SMS_UNAVAILABLE"));
    }

    @Test
    void triesAndTimesAreObeyed() {
        Phone phone = signIn(newMember("STAFF"), "2580");
        SignInLimits limits = with(Map.of("jewel.sign-in.pin-tries", "1", "jewel.sign-in.session-idle", "2m",
                "jewel.sign-in.otp-tries", "1"));
        byte[] key = new Secrets(SecretsTest.keys(1)).tokenHash(phone.phoneKey());
        byte[] token = new Secrets(SecretsTest.keys(1)).tokenHash(phone.token());
        clock.advance(Duration.ofMinutes(3));
        assertThat(found(c -> new Sessions(clock, limits).find(c, token))).isFalse();
        assertThat(me(phone.token()).status()).as("the normal limit is longer").isEqualTo(200);

        Devices devices = new Devices(clock, limits);
        Devices.Try only = tx.run(c -> devices.countTry(c, key)).orElseThrow();
        assertThat(only.triesLeft()).isZero();
        assertThat(found(c -> devices.countTry(c, key))).isFalse();

        UUID id = UUID.fromString(askOtp(newMobile()).json().path("requestId").asString(""));
        OtpRequests otps = new OtpRequests(clock, limits);
        assertThat(found(c -> otps.countTry(c, id))).isTrue();
        assertThat(found(c -> otps.countTry(c, id))).isFalse();
    }

    private boolean found(Function<JdbcClient, Optional<?>> query) {
        return tx.run(c -> query.apply(c).isPresent());
    }
}
