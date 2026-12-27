package app.jewel.signin.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code session} table. */
@Component
public class Sessions {

    static final Duration IDLE = Duration.ofMinutes(15);
    static final Duration TOKEN_LIFE = Duration.ofMinutes(60);
    static final Duration LONGEST = Duration.ofHours(12);
    /** Writing the time on every request would be wasteful, so a session may last up to this much less when idle. */
    private static final Duration RECORD_EVERY = Duration.ofMinutes(1);

    /** A session that is within its time limits, on a phone that is not revoked. Shop ids are null until chosen. */
    public record Live(UUID id, UUID deviceId, UUID userId, boolean platformAdmin, Instant otpAt, UUID tenantId,
            UUID membershipId, boolean asPlatformAdmin, Instant lastSeenAt) {
    }

    private final Clock clock;

    Sessions(Clock clock) {
        this.clock = clock;
    }

    public void add(JdbcClient c, UUID id, UUID deviceId, byte[] tokenHash) {
        c.sql("""
                insert into session (id, token_hash, device_id, created_at, token_issued_at, last_seen_at)
                values (:id, :h, :d, :now, :now, :now)
                """).param("id", id).param("h", tokenHash).param("d", deviceId)
                .param("now", DbTime.of(clock.instant())).update();
    }

    public void chooseShop(JdbcClient c, UUID id, ShopAccess shop) {
        c.sql("update session set tenant_id = :t, membership_id = :m, as_platform_admin = false where id = :id")
                .param("t", shop.tenantId()).param("m", shop.membershipId()).param("id", id).update();
    }

    public void choosePlatform(JdbcClient c, UUID id) {
        c.sql("update session set tenant_id = null, membership_id = null, as_platform_admin = true where id = :id")
                .param("id", id).update();
    }

    /** The old token stops at once. The session's own time limit does not move. */
    public void replaceToken(JdbcClient c, UUID id, byte[] tokenHash) {
        c.sql("update session set token_hash = :h, token_issued_at = :now, last_seen_at = :now where id = :id")
                .param("h", tokenHash).param("now", DbTime.of(clock.instant())).param("id", id).update();
    }

    public void end(JdbcClient c, UUID id) {
        c.sql("update session set ended_at = :now where id = :id and ended_at is null")
                .param("now", DbTime.of(clock.instant())).param("id", id).update();
    }

    /** Checks the limits of LLD 4.4 that belong to the session and the phone. */
    public Optional<Live> find(JdbcClient c, byte[] tokenHash) {
        Instant now = clock.instant();
        Optional<Live> live = c.sql("""
                select s.id, s.device_id, d.app_user_id, u.is_platform_admin, d.otp_verified_at, s.tenant_id,
                       s.membership_id, s.as_platform_admin, s.last_seen_at
                from session s
                join device d on d.id = s.device_id
                join app_user u on u.id = d.app_user_id
                where s.token_hash = :h and s.ended_at is null and d.revoked_at is null
                  and s.last_seen_at > :idle and s.token_issued_at > :token and s.created_at > :longest
                """).param("h", tokenHash).param("idle", DbTime.of(now.minus(IDLE)))
                .param("token", DbTime.of(now.minus(TOKEN_LIFE))).param("longest", DbTime.of(now.minus(LONGEST)))
                .query((r, n) -> new Live(r.getObject("id", UUID.class), r.getObject("device_id", UUID.class),
                        r.getObject("app_user_id", UUID.class), r.getBoolean("is_platform_admin"),
                        DbTime.read(r, "otp_verified_at"), r.getObject("tenant_id", UUID.class),
                        r.getObject("membership_id", UUID.class), r.getBoolean("as_platform_admin"),
                        DbTime.read(r, "last_seen_at"))).optional();
        live.filter(s -> !s.lastSeenAt().plus(RECORD_EVERY).isAfter(now)).ifPresent(s ->
                c.sql("update session set last_seen_at = :now where id = :id")
                        .param("now", DbTime.of(now)).param("id", s.id()).update());
        return live;
    }
}
