package app.jewel.signin.internal;

import app.jewel.shared.time.DbTime;
import java.net.InetAddress;
import java.sql.Types;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What happened in sign-in, to whom and from where. Never a mobile number, OTP, PIN or token. */
@Component
public class SignInLog {

    public enum Event {
        OTP_REQUESTED, OTP_RIGHT, OTP_WRONG, OTP_EXPIRED, PIN_SET,
        PIN_RIGHT, PIN_WRONG, PIN_LOCKED, PIN_CHANGED,
        SIGNED_OUT, PHONE_REMOVED
    }

    private final Clock clock;

    SignInLog(Clock clock) {
        this.clock = clock;
    }

    /** Any of the ids and the address may be null. */
    public void write(JdbcClient c, Event event, UUID userId, UUID tenantId, UUID deviceId, InetAddress ip) {
        c.sql("""
                insert into sign_in_log (at, app_user_id, tenant_id, device_id, event, ip)
                values (:at, :u, :t, :d, :e, cast(:ip as inet))
                """).param("at", DbTime.of(clock.instant())).param("u", userId, Types.OTHER)
                .param("t", tenantId, Types.OTHER).param("d", deviceId, Types.OTHER).param("e", event.name())
                .param("ip", ip == null ? null : ip.getHostAddress(), Types.VARCHAR).update();
    }
}
