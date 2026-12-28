package app.jewel.setup;

import app.jewel.audit.Audit;
import app.jewel.setup.Carat.Metal;
import app.jewel.setup.internal.CaratStore;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.error.Unique;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Items;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Pattern;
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
@RequestMapping("/api/v1/settings/carats")
class CaratController {

    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9 .-]{0,9}");

    private final TenantTx tenantTx;
    private final CaratStore store;
    private final Audit audit;

    CaratController(TenantTx tenantTx, CaratStore store, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.audit = audit;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Items<Carat> list(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), store::all));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Carat add(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        Metal metal = f.choice("metal", null, Metal.class);
        String code = f.code("code", null, CODE, Need.REQUIRED);
        return Unique.or("NAME_IN_USE", () -> tenantTx.run(person.tenantId(), tx -> {
            Carat c = read(f, new Carat(null, metal, code, null, store.nextPlace(tx), true, 0), 0);
            UUID id = store.add(tx, person.tenantId(), c);
            audit.record(tx, person.tenantId(), person.membershipId(), "CARAT_ADDED", "carat", id, null, c, null);
            return store.find(tx, id).orElseThrow();
        }));
    }

    @RequiresRole(Role.OWNER)
    @PatchMapping("/{id}")
    Carat change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        f.refuse("metal");
        f.refuse("code");
        int version = f.version();
        return tenantTx.run(person.tenantId(), tx -> {
            Carat now = store.find(tx, id).orElseThrow(ApiException::notFound);
            Carat next = read(f, now, version);
            if (version != now.version()) {
                throw ApiException.versionChanged();
            }
            if (next.equals(now)) {
                return now;
            }
            if (!store.change(tx, next)) {
                throw ApiException.versionChanged();
            }
            audit.record(tx, person.tenantId(), person.membershipId(), "CARAT_CHANGED", "carat", id, now, next, null);
            return store.find(tx, id).orElseThrow();
        });
    }

    private static Carat read(Fields f, Carat now, int version) {
        BigDecimal fineness = f.decimal("fineness", now.fineness(), 3, 1, Need.REQUIRED);
        if (fineness != null && fineness.signum() == 0) {
            f.invalid("fineness");
        }
        Integer place = f.integer("sortOrder", now.sortOrder(), 0, 999);
        Boolean active = f.flag("active", now.active());
        f.check();
        return new Carat(now.id(), now.metal(), now.code(), fineness, place, active, version);
    }
}
