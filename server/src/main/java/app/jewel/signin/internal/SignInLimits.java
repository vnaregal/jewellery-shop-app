package app.jewel.signin.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Times and counts that may need changing without a new build (LLD 11.2, ADR-12). The defaults are the design's. */
@ConfigurationProperties("jewel.sign-in")
public record SignInLimits(
        @DefaultValue("5m") Duration otpLife,
        @DefaultValue("5") int otpTries,
        @DefaultValue("10m") Duration setupLife,
        @DefaultValue("2000") int smsPerDay,
        @DefaultValue("5") int pinTries,
        @DefaultValue("30d") Duration phoneUnused,
        @DefaultValue("15m") Duration sessionIdle,
        @DefaultValue("60m") Duration tokenLife,
        @DefaultValue("12h") Duration sessionLongest) {

    public SignInLimits {
        positive("otp-life", otpLife);
        positive("otp-tries", otpTries);
        positive("setup-life", setupLife);
        positive("sms-per-day", smsPerDay);
        positive("pin-tries", pinTries);
        positive("phone-unused", phoneUnused);
        positive("session-idle", sessionIdle);
        positive("token-life", tokenLife);
        positive("session-longest", sessionLongest);
    }

    private static void positive(String setting, Duration value) {
        positive(setting, value.isPositive() ? 1 : 0);
    }

    private static void positive(String setting, int value) {
        if (value <= 0) {
            throw new IllegalArgumentException("jewel.sign-in." + setting + " must be more than 0");
        }
    }
}
