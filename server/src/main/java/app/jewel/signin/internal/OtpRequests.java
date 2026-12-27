package app.jewel.signin.internal;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.time.DbTime;
import java.net.InetAddress;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code otp_request} table: its rows are both the codes and the count for the limits (LLD 4.5). */
@Component
public class OtpRequests {

    public static final Duration WAIT = Duration.ofSeconds(30);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final int PER_NUMBER = 5;
    private static final int PER_INSTALLATION = 10;
    private static final int PER_ADDRESS = 100;
    /** Any fixed number no other lock uses. */
    private static final long LIMITS_LOCK = 0x4A45574F5450L;

    private final Clock clock;
    private final SignInLimits limits;

    OtpRequests(Clock clock, SignInLimits limits) {
        this.clock = clock;
        this.limits = limits;
    }

    /**
     * Refuses a request over a limit. Holds a lock until the row is saved, so requests at one moment all count.
     * A caller already over a limit is refused before the lock: waiting for it would hold a database connection.
     */
    public void checkLimits(JdbcClient c, String mobile, String installId, InetAddress ip) {
        checkCounts(c, mobile, installId, ip);
        c.sql("select pg_advisory_xact_lock(:k)").param("k", LIMITS_LOCK).query().singleRow();
        checkCounts(c, mobile, installId, ip);
    }

    private void checkCounts(JdbcClient c, String mobile, String installId, InetAddress ip) {
        limit(c, "mobile = :v", mobile, 1, WAIT);
        limit(c, "mobile = :v", mobile, PER_NUMBER, HOUR);
        limit(c, "install_id = :v", installId, PER_INSTALLATION, HOUR);
        limit(c, "ip = cast(:v as inet)", ip.getHostAddress(), PER_ADDRESS, HOUR);
        // Only messages really sent count here: invented numbers must not close sign-in for everyone.
        int today = c.sql("select count(*) from otp_request where created_at > :since and otp_hash is not null")
                .param("since", DbTime.of(clock.instant().minus(Duration.ofDays(1)))).query(Integer.class).single();
        if (today >= limits.smsPerDay()) {
            throw new ApiException(503, "SMS_UNAVAILABLE");
        }
    }

    private void limit(JdbcClient c, String who, String value, int max, Duration window) {
        Instant now = clock.instant();
        List<OffsetDateTime> latest = c.sql("select created_at from otp_request where " + who
                        + " and created_at > :since order by created_at desc limit :max")
                .param("v", value).param("since", DbTime.of(now.minus(window))).param("max", max)
                .query(OffsetDateTime.class).list();
        if (latest.size() == max) {
            Duration wait = Duration.between(now, latest.getLast().toInstant().plus(window));
            throw new ApiException(429, "TOO_MANY_REQUESTS",
                    Map.of("retryAfterSeconds", (int) wait.plusMillis(999).toSeconds()));
        }
    }

    /** {@code otpHash} is null when no SMS is sent. No code will match such a row. */
    public void save(JdbcClient c, UUID id, String mobile, UUID userId, byte[] otpHash, String installId, InetAddress ip) {
        Instant now = clock.instant();
        c.sql("""
                insert into otp_request (id, mobile, app_user_id, otp_hash, install_id, ip, created_at, expires_at)
                values (:id, :m, :u, :h, :i, cast(:ip as inet), :now, :until)
                """).param("id", id).param("m", mobile).param("u", userId, Types.OTHER).param("h", otpHash, Types.BINARY)
                .param("i", installId).param("ip", ip.getHostAddress())
                .param("now", DbTime.of(now)).param("until", DbTime.of(now.plus(limits.otpLife()))).update();
    }

    /** {@code otpHash} is null when no SMS was sent; then {@code userId} may be null too. */
    public record Try(UUID userId, byte[] otpHash) {
    }

    /** Uses up one try. Empty when the code is unknown, used, too old or out of tries. */
    public Optional<Try> countTry(JdbcClient c, UUID id) {
        return c.sql("""
                update otp_request set tries = tries + 1
                where id = :id and used_at is null and expires_at > :now and tries < :max
                returning app_user_id, otp_hash
                """).param("id", id).param("now", DbTime.of(clock.instant())).param("max", limits.otpTries())
                .query((r, n) -> new Try(r.getObject("app_user_id", UUID.class), r.getBytes("otp_hash"))).optional();
    }

    /**
     * After a refused try: whether to log it. True once for a request, and never for an id that does not exist, so that
     * a caller without an account cannot fill the log.
     */
    public boolean firstRefusal(JdbcClient c, UUID id) {
        return c.sql("update otp_request set refusal_logged = true where id = :id and not refusal_logged")
                .param("id", id).update() == 1;
    }

    public UUID userOf(JdbcClient c, UUID id) {
        return c.sql("select app_user_id from otp_request where id = :id").param("id", id)
                .query((r, n) -> Optional.ofNullable(r.getObject("app_user_id", UUID.class))).single().orElse(null);
    }

    /** False when the same code was used a moment earlier. */
    public boolean markUsed(JdbcClient c, UUID id, byte[] setupTokenHash) {
        return c.sql("update otp_request set used_at = :now, setup_token_hash = :h where id = :id and used_at is null")
                .param("now", DbTime.of(clock.instant())).param("h", setupTokenHash).param("id", id).update() == 1;
    }

    /** Whose number was proved, and when. */
    public record Proof(UUID userId, Instant otpAt) {
    }

    /** Uses up a setup token. Empty when it is unknown, used or too old. */
    public Optional<Proof> useSetupToken(JdbcClient c, byte[] setupTokenHash) {
        Instant now = clock.instant();
        return c.sql("""
                update otp_request set setup_used_at = :now
                where setup_token_hash = :h and setup_used_at is null and used_at > :oldest
                returning app_user_id, used_at
                """).param("now", DbTime.of(now)).param("h", setupTokenHash)
                .param("oldest", DbTime.of(now.minus(limits.setupLife())))
                .query((r, n) -> new Proof(r.getObject("app_user_id", UUID.class), DbTime.read(r, "used_at"))).optional();
    }

    void smsStatus(JdbcClient c, UUID id, boolean sent) {
        c.sql("update otp_request set sms_status = :s where id = :id")
                .param("s", sent ? "SENT" : "FAILED").param("id", id).update();
    }
}
