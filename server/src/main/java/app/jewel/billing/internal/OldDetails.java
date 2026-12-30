package app.jewel.billing.internal;

import app.jewel.audit.Audit;
import app.jewel.shared.request.RequestId;
import app.jewel.shared.tenant.EveryShop;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Bills, payments and handovers keep a hidden customer's details for as long as tax law may ask for them, and lose them then
 * (FR-CUS-04). The database function decides which records are old enough and changes nothing else. With two server copies,
 * one does the work.
 */
@Component
class OldDetails {

    /** Stands for the server in the audit, where nobody asked for the change. */
    static final UUID SERVER = new UUID(0, 0);

    private static final String SETTING = "jewel.records.keep-years";
    private static final int LEAST = 7;
    private static final int MOST = 30;
    private static final long LOCK = 0x4A45574F4C44L;
    /** So many orders the function takes at a time. */
    private static final int STEP = 500;

    private final EveryShop shops;
    private final TenantTx tenantTx;
    private final ShopDay days;
    private final Audit audit;
    private final int years;

    OldDetails(EveryShop shops, TenantTx tenantTx, ShopDay days, Audit audit, @Value("${" + SETTING + "}") String years) {
        this.shops = shops;
        this.tenantTx = tenantTx;
        this.days = days;
        this.audit = audit;
        this.years = checked(number(years));
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            throw wrong(e);
        }
    }

    static int checked(int years) {
        if (years < LEAST || years > MOST) {
            throw wrong(null);
        }
        return years;
    }

    private static IllegalStateException wrong(Exception cause) {
        return new IllegalStateException(SETTING + " must be a whole number from " + LEAST + " to " + MOST, cause);
    }

    /** The last day of the newest financial year (1 April to 31 March) that ended this many years ago. */
    static LocalDate lastDay(LocalDate today, int years) {
        int ended = today.getMonthValue() >= Month.APRIL.getValue() ? today.getYear() : today.getYear() - 1;
        return LocalDate.of(ended - years, Month.MARCH, 31);
    }

    /** 02:30 in India. */
    @Scheduled(cron = "0 0 21 * * *", zone = "UTC")
    void clean() {
        try (var id = MDC.putCloseable(RequestId.LOG_KEY, "old-details")) {
            shops.run("Erasing old details", this::clean);
        }
    }

    private void clean(UUID shop) {
        int erased;
        do {
            erased = tenantTx.run(shop, tx -> step(tx, shop));
        } while (erased == STEP);
    }

    private int step(JdbcClient tx, UUID shop) {
        if (!tx.sql("select pg_try_advisory_xact_lock(:k)").param("k", LOCK).query(Boolean.class).single()) {
            return 0;
        }
        List<UUID> jobs = tx.sql("select erase_old_details(:newest)").param("newest", lastDay(days.today(tx, shop), years))
                .query(UUID.class).list();
        jobs.forEach(job -> audit.record(tx, shop, SERVER, "DETAILS_ERASED", "job", job, null, null, null));
        return jobs.size();
    }
}
