package app.jewel.platform.internal;

import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** What the administrator changed, saved in the same transaction as the change. */
@Component
public class PlatformAudit {

    private final JsonMapper json;
    private final Clock clock;

    PlatformAudit(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    /** {@code tenantId}, {@code before} and {@code reason} may be null. */
    public void record(JdbcClient tx, UUID appUserId, UUID tenantId, String action, Map<String, ?> before,
            Map<String, ?> after, String reason) {
        tx.sql("""
                insert into platform_audit (at, app_user_id, tenant_id, action, old_value, new_value, reason)
                values (:at, :by, :t, :action, cast(:old as jsonb), cast(:new as jsonb), :reason)
                """).param("at", DbTime.of(clock.instant())).param("by", appUserId).param("t", tenantId)
                .param("action", action).param("old", before == null ? null : json.writeValueAsString(before))
                .param("new", after == null ? null : json.writeValueAsString(after)).param("reason", reason).update();
    }
}
