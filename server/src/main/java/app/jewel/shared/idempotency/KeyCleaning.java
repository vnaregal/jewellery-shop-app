package app.jewel.shared.idempotency;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes request keys after 7 days, with the customer details in their saved answers (LLD 5.2, 11.1).
 * It goes through the shops one at a time. With two server copies, one does the work.
 */
@Component
class KeyCleaning {

    private static final Logger LOG = LoggerFactory.getLogger(KeyCleaning.class);
    private static final long LOCK = 0x4A45574B4559L;
    private static final Duration KEPT = Duration.ofDays(7);
    /** Small steps, so that no single statement comes near the 5-second limit. */
    private static final int STEP = 5000;

    private final PlainTx plainTx;
    private final TenantTx tenantTx;
    private final Clock clock;

    KeyCleaning(PlainTx plainTx, TenantTx tenantTx, Clock clock) {
        this.plainTx = plainTx;
        this.tenantTx = tenantTx;
        this.clock = clock;
    }

    /** 02:00 in India. */
    @Scheduled(cron = "0 30 20 * * *", zone = "UTC")
    void clean() {
        List<UUID> shops = plainTx.run(c -> c.sql("select id from tenant order by id").query(UUID.class).list());
        for (UUID shop : shops) {
            try {
                clean(shop);
            } catch (RuntimeException e) {
                LOG.error("Request keys of shop {} were not cleaned", shop, e); // the other shops still are
            }
        }
    }

    private void clean(UUID shop) {
        int deleted;
        do {
            deleted = tenantTx.run(shop, c -> {
                boolean mine = c.sql("select pg_try_advisory_xact_lock(:k)").param("k", LOCK).query(Boolean.class).single();
                return !mine ? 0 : c.sql("""
                        delete from request_key where (tenant_id, member_id, key) in (
                            select tenant_id, member_id, key from request_key where created_at < :before limit :step)
                        """).param("before", DbTime.of(clock.instant().minus(KEPT))).param("step", STEP).update();
            });
        } while (deleted == STEP);
    }
}
