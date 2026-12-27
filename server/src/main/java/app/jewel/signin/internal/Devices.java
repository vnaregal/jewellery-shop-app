package app.jewel.signin.internal;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code device} table: phones that have a PIN. */
@Component
public class Devices {

    private final Clock clock;

    Devices(Clock clock) {
        this.clock = clock;
    }

    /** {@code otpAt} is when the person proved the number: a sign-out by the owner before it no longer counts. */
    public void add(JdbcClient c, UUID id, UUID userId, byte[] phoneKeyHash, String pinHash, Instant otpAt,
            String platform, String model) {
        c.sql("""
                insert into device (id, app_user_id, phone_key_hash, pin_hash, otp_verified_at, last_used_at, platform, model)
                values (:id, :u, :k, :p, :otp, :now, :os, :model)
                """).param("id", id).param("u", userId).param("k", phoneKeyHash).param("p", pinHash)
                .param("otp", DbTime.of(otpAt)).param("now", DbTime.of(clock.instant())).param("os", platform)
                .param("model", model, Types.VARCHAR).update();
    }
}
