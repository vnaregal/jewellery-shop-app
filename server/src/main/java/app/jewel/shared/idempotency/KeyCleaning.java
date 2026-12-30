package app.jewel.shared.idempotency;

import app.jewel.shared.tenant.EveryShop;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes request keys after 7 days, with the customer details in their saved answers (LLD 5.2, 11.1).
 * It goes through the shops one at a time. With two server copies, one does the work.
 */
@Component
class KeyCleaning {

    private static final long LOCK = 0x4A45574B4559L;
    private static final Duration KEPT = Duration.ofDays(7);
    /** Small steps, so that no single statement comes near the 5-second limit. */
    private static final int STEP = 5000;

    private final EveryShop shops;
    private final TenantTx tenantTx;
    private final Clock clock;

    KeyCleaning(EveryShop shops, TenantTx tenantTx, Clock clock) {
        this.shops = shops;
        this.tenantTx = tenantTx;
        this.clock = clock;
    }

    /** 02:00 in India. */
    @Scheduled(cron = "0 30 20 * * *", zone = "UTC")
    void clean() {
        shops.run("Cleaning of request keys", this::clean);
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
