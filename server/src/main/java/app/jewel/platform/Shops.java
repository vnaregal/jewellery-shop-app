package app.jewel.platform;

import app.jewel.platform.internal.ForShop;
import app.jewel.platform.internal.PlanStore;
import app.jewel.platform.internal.PlanStore.Plan;
import app.jewel.platform.internal.PlatformAudit;
import app.jewel.platform.internal.ShopStore;
import app.jewel.platform.internal.ShopStore.ShopRow;
import app.jewel.setup.Members;
import app.jewel.setup.NewShop;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.KeyReusedException;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Changes the administrator makes to shops. */
@Component
class Shops {

    record Start(NewShop.Details details, String ownerName, String ownerMobile, UUID planId, LocalDate startsOn,
            LocalDate endsOn) {
    }

    private final ForShop shops;
    private final ShopStore store;
    private final PlanStore plans;
    private final NewShop newShop;
    private final Members members;
    private final PlatformAudit audit;

    Shops(ForShop shops, ShopStore store, PlanStore plans, NewShop newShop, Members members, PlatformAudit audit) {
        this.shops = shops;
        this.store = store;
        this.plans = plans;
        this.newShop = newShop;
        this.members = members;
        this.audit = audit;
    }

    /**
     * Makes the shop and everything its owner needs to begin, or nothing. {@code key} becomes the shop's ID, so the
     * same request sent again finds the shop it made.
     */
    ShopRow create(UUID key, String requestHash, Start start, UUID administrator) {
        return shops.runForShop(key, tx -> {
            if (!store.add(tx, key, start.details().name())) {
                if (!store.requestHash(tx, key).equals(java.util.Optional.of(requestHash))) {
                    throw new KeyReusedException();
                }
                return store.find(tx, key).orElseThrow();
            }
            addPlan(tx, key, start.planId(), start.startsOn(), start.endsOn(), administrator);
            newShop.start(tx, key, start.details());
            UUID owner = members.addOwner(tx, key, start.ownerName(), start.ownerMobile());
            audit.record(tx, administrator, key, "SHOP_CREATED", null, Map.of("name", start.details().name(),
                    "ownerId", owner, "planId", start.planId(), "startsOn", start.startsOn(), "endsOn", start.endsOn(),
                    "requestHash", requestHash), null);
            return store.find(tx, key).orElseThrow();
        });
    }

    private void addPlan(JdbcClient tx, UUID shop, UUID planId, LocalDate startsOn, LocalDate endsOn, UUID by) {
        if (plans.find(tx, planId).filter(Plan::active).isEmpty()) {
            throw ApiException.invalidField("planId");
        }
        store.addPlan(tx, shop, planId, startsOn, endsOn, by);
    }
}
