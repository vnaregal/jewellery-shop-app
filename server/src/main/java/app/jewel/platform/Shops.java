package app.jewel.platform;

import app.jewel.platform.internal.ForShop;
import app.jewel.platform.internal.PlanStore;
import app.jewel.platform.internal.PlanStore.Plan;
import app.jewel.platform.internal.PlatformAudit;
import app.jewel.platform.internal.ShopStore;
import app.jewel.platform.internal.ShopStore.ShopRow;
import app.jewel.platform.internal.ShopStore.Status;
import app.jewel.setup.Members;
import app.jewel.setup.Members.Owner;
import app.jewel.setup.NewShop;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.KeyReusedException;
import app.jewel.shared.tenant.PlainTx;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Changes the administrator makes to shops. */
@Component
class Shops {

    record Start(NewShop.Details details, String ownerName, String ownerMobile, UUID planId, LocalDate startsOn,
            LocalDate endsOn) {
    }

    private final PlainTx plainTx;
    private final ForShop shops;
    private final ShopStore store;
    private final PlanStore plans;
    private final NewShop newShop;
    private final Members members;
    private final PlatformAudit audit;

    Shops(PlainTx plainTx, ForShop shops, ShopStore store, PlanStore plans, NewShop newShop, Members members,
            PlatformAudit audit) {
        this.plainTx = plainTx;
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
                if (!store.requestHash(tx, key).equals(Optional.of(requestHash))) {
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

    /** From the administrator's next request on, everyone in a blocked shop is refused. */
    ShopRow setStatus(UUID id, int version, Status status, String reason, UUID administrator) {
        return plainTx.run(tx -> {
            ShopRow now = find(tx, id, version);
            if (now.status() == status) {
                return now;
            }
            change(tx, id, version, status);
            audit.record(tx, administrator, id, status == Status.BLOCKED ? "SHOP_BLOCKED" : "SHOP_REACTIVATED",
                    Map.of("status", now.status()), Map.of("status", status), reason);
            return store.find(tx, id).orElseThrow();
        });
    }

    /** Records a renewal, or corrects the plan recorded before: the last one counts. */
    ShopRow recordPlan(UUID id, int version, UUID planId, LocalDate startsOn, LocalDate endsOn, UUID administrator) {
        return plainTx.run(tx -> {
            find(tx, id, version);
            change(tx, id, version, null);
            addPlan(tx, id, planId, startsOn, endsOn, administrator);
            audit.record(tx, administrator, id, "PLAN_RECORDED", null,
                    Map.of("planId", planId, "startsOn", startsOn, "endsOn", endsOn), null);
            return store.find(tx, id).orElseThrow();
        });
    }

    private ShopRow find(JdbcClient tx, UUID id, int version) {
        ShopRow now = store.find(tx, id).orElseThrow(ApiException::notFound);
        if (now.version() != version) {
            throw ApiException.versionChanged();
        }
        return now;
    }

    private void change(JdbcClient tx, UUID id, int version, Status status) {
        if (!store.change(tx, id, version, status)) {
            throw ApiException.versionChanged();
        }
    }

    /** {@code ownerId} may be null when the shop has one active owner. */
    void changeOwnerNumber(UUID id, UUID ownerId, String mobile, String reason, UUID administrator) {
        shops.runForShop(id, tx -> {
            store.find(tx, id).orElseThrow(ApiException::notFound);
            Owner owner = ownerOf(members.activeOwners(tx), ownerId);
            members.moveToNumber(tx, owner.id(), mobile).ifPresent(old ->
                    audit.record(tx, administrator, id, "OWNER_NUMBER_CHANGED",
                            Map.of("ownerId", owner.id(), "mobile", old),
                            Map.of("ownerId", owner.id(), "mobile", mobile), reason));
            return null;
        });
    }

    private static Owner ownerOf(List<Owner> owners, UUID wanted) {
        if (wanted == null && owners.size() > 1) {
            throw new ApiException(409, "OWNER_NEEDED", Map.of("owners", owners));
        }
        return owners.stream().filter(o -> wanted == null || o.id().equals(wanted)).findFirst()
                .orElseThrow(ApiException::notFound);
    }

    private void addPlan(JdbcClient tx, UUID shop, UUID planId, LocalDate startsOn, LocalDate endsOn, UUID by) {
        if (plans.find(tx, planId).filter(Plan::active).isEmpty()) {
            throw ApiException.invalidField("planId");
        }
        store.addPlan(tx, shop, planId, startsOn, endsOn, by);
    }
}
