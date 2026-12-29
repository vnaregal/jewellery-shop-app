package app.jewel.shared.idempotency;

import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Repeat-safe saves (LLD 5.2, ADR-11). Call both methods inside one {@code TenantTx.run}, in the same
 * transaction as the work: the key and the work are saved together or not at all, and a second request
 * with the same key waits for the first to finish.
 */
public final class RequestKeys {

    private final Clock clock;

    public RequestKeys(Clock clock) {
        this.clock = clock;
    }

    public Begin begin(JdbcClient tx, UUID tenantId, UUID memberId, UUID key, String route, byte[] bodyHash) {
        int inserted = tx.sql("""
                INSERT INTO request_key (tenant_id, member_id, key, route, body_hash, created_at)
                VALUES (:tenant, :member, :key, :route, :hash, :now)
                ON CONFLICT (tenant_id, member_id, key) DO NOTHING
                """)
                .param("tenant", tenantId).param("member", memberId).param("key", key)
                .param("route", route).param("hash", bodyHash)
                .param("now", DbTime.of(clock.instant())).update();
        if (inserted == 1) {
            return new Fresh();
        }
        record Stored(String route, byte[] hash, Integer status, String response) {
        }
        Stored stored = tx.sql("""
                SELECT route, body_hash, http_status, response::text
                FROM request_key WHERE tenant_id = :tenant AND member_id = :member AND key = :key
                """)
                .param("tenant", tenantId).param("member", memberId).param("key", key)
                .query((rs, n) -> new Stored(rs.getString(1), rs.getBytes(2),
                        (Integer) rs.getObject(3), rs.getString(4)))
                .single();
        if (!stored.route().equals(route) || !Arrays.equals(stored.hash(), bodyHash)) {
            throw new KeyReusedException();
        }
        if (stored.status() == null) {
            // Committed without complete(): running the work again could save a second payment.
            throw new IllegalStateException("request key has no stored answer; complete() was not called");
        }
        return new Replay(stored.status(), stored.response());
    }

    public void complete(JdbcClient tx, UUID tenantId, UUID memberId, UUID key, int httpStatus, String responseJson) {
        int updated = tx.sql("""
                UPDATE request_key SET http_status = :status, response = CAST(:response AS jsonb)
                WHERE tenant_id = :tenant AND member_id = :member AND key = :key
                """)
                .param("status", httpStatus).param("response", responseJson)
                .param("tenant", tenantId).param("member", memberId).param("key", key).update();
        if (updated != 1) {
            throw new IllegalStateException("request key not found: begin() must come first");
        }
    }
}
