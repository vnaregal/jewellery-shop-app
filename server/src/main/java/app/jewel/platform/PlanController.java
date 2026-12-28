package app.jewel.platform;

import app.jewel.platform.internal.PlanStore;
import app.jewel.platform.internal.PlanStore.Plan;
import app.jewel.platform.internal.PlatformAudit;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.error.Unique;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Items;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/platform/plans")
class PlanController {

    private final PlainTx plainTx;
    private final PlanStore store;
    private final PlatformAudit audit;

    PlanController(PlainTx plainTx, PlanStore store, PlatformAudit audit) {
        this.plainTx = plainTx;
        this.store = store;
        this.audit = audit;
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @GetMapping
    Items<Plan> list() {
        return new Items<>(plainTx.run(store::all));
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Plan add(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Plan plan = read(Fields.of(body), new Plan(null, null, null, true, 0), 0);
        return Unique.or("NAME_IN_USE", () -> plainTx.run(tx -> {
            Plan added = store.find(tx, store.add(tx, plan)).orElseThrow();
            audit.record(tx, person.userId(), null, "PLAN_ADDED", null, values(added), null);
            return added;
        }));
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @PatchMapping("/{id}")
    Plan change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        int version = f.version();
        return Unique.or("NAME_IN_USE", () -> plainTx.run(tx -> {
            Plan now = store.find(tx, id).orElseThrow(ApiException::notFound);
            Plan next = read(f, now, version);
            if (version != now.version()) {
                throw ApiException.versionChanged();
            }
            if (next.equals(now)) {
                return now;
            }
            if (!store.change(tx, next)) {
                throw ApiException.versionChanged();
            }
            audit.record(tx, person.userId(), null, "PLAN_CHANGED", values(now), values(next), null);
            return store.find(tx, id).orElseThrow();
        }));
    }

    private static Plan read(Fields f, Plan now, int version) {
        String name = f.text("name", now.name(), 60, Need.REQUIRED);
        BigDecimal price = f.decimal("monthlyPrice", now.monthlyPrice(), 12, 2, Need.REQUIRED);
        Boolean active = f.flag("active", now.active());
        f.check();
        return new Plan(now.id(), name, price, active, version);
    }

    private static Map<String, ?> values(Plan p) {
        return Map.of("id", p.id(), "name", p.name(), "monthlyPrice", p.monthlyPrice(), "active", p.active());
    }
}
