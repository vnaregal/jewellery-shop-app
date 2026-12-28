package app.jewel.platform;

import app.jewel.platform.internal.ShopStore;
import app.jewel.platform.internal.ShopStore.ShopRow;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.time.ShopDay;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Stops new orders, repairs and sales after a shop's plan has ended. Everything else still works (LLD 7.6). */
@Component
public class StartWork {

    private final ShopStore store;
    private final ShopDay days;

    StartWork(ShopStore store, ShopDay days) {
        this.store = store;
        this.days = days;
    }

    /** The last day of the plan is still allowed. */
    public void requireCanStartWork(JdbcClient tx, UUID tenantId) {
        LocalDate end = store.find(tx, tenantId).map(ShopRow::planEndsOn).orElse(null);
        if (end == null || days.today(tx, tenantId).isAfter(end)) {
            throw new ApiException(403, "PLAN_EXPIRED");
        }
    }
}
