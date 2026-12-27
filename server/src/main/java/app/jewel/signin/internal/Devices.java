package app.jewel.signin.internal;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code device} table: phones that have a PIN. */
@Component
public class Devices {

    private static final int MAX_FAILS = 5;
    private static final Duration UNUSED = Duration.ofDays(30);

    /** A counted try. The PIN has not been compared yet. */
    public record Try(UUID deviceId, UUID userId, String pinHash, Instant otpAt, int fails) {

        public int triesLeft() {
            return MAX_FAILS - fails;
        }
    }

    private final Clock clock;

    Devices(Clock clock) {
        this.clock = clock;
    }

    /** Counts one try before the PIN is compared. Empty when the phone is unknown, locked or long unused. */
    public Optional<Try> countTry(JdbcClient c, byte[] phoneKeyHash) {
        return countTry(c, "phone_key_hash", phoneKeyHash);
    }

    public Optional<Try> countTry(JdbcClient c, UUID deviceId) {
        return countTry(c, "id", deviceId);
    }

    private Optional<Try> countTry(JdbcClient c, String column, Object value) {
        return c.sql("update device set pin_fails = pin_fails + 1 where " + column + """
                 = :v and revoked_at is null and pin_fails < :max and last_used_at > :oldest
                returning id, app_user_id, pin_hash, otp_verified_at, pin_fails
                """).param("v", value).param("max", MAX_FAILS)
                .param("oldest", DbTime.of(clock.instant().minus(UNUSED)))
                .query((r, n) -> new Try(r.getObject("id", UUID.class), r.getObject("app_user_id", UUID.class),
                        r.getString("pin_hash"), DbTime.read(r, "otp_verified_at"), r.getInt("pin_fails"))).optional();
    }

    /** After the right PIN. False when wrong tries at the same moment have locked the phone. */
    public boolean resetTries(JdbcClient c, UUID id) {
        return c.sql("update device set pin_fails = 0, last_used_at = :now where id = :id and revoked_at is null")
                .param("now", DbTime.of(clock.instant())).param("id", id).update() == 1;
    }

    public void changePin(JdbcClient c, UUID id, String pinHash) {
        c.sql("update device set pin_hash = :h where id = :id").param("h", pinHash).param("id", id).update();
    }

    /** When this phone last proved its number with an OTP. */
    public Instant otpAt(JdbcClient c, UUID id) {
        return c.sql("select otp_verified_at from device where id = :id").param("id", id)
                .query((r, n) -> DbTime.read(r, "otp_verified_at")).single();
    }

    /** Also ends every session of the phone, because the check on each request reads this. */
    public void revoke(JdbcClient c, UUID id) {
        c.sql("update device set revoked_at = :now where id = :id and revoked_at is null")
                .param("now", DbTime.of(clock.instant())).param("id", id).update();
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
