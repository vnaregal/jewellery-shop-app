package app.jewel.setup;

import app.jewel.audit.Audit;
import app.jewel.setup.internal.Category;
import app.jewel.setup.internal.Category.WastageType;
import app.jewel.setup.internal.CategoryStore;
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
@RequestMapping("/api/v1/settings/categories")
class CategoryController {

    private static final Pattern HSN = Pattern.compile("[0-9]{4}|[0-9]{6}|[0-9]{8}");
    private static final BigDecimal ALL = new BigDecimal("100");

    private final TenantTx tenantTx;
    private final CategoryStore store;
    private final Audit audit;

    CategoryController(TenantTx tenantTx, CategoryStore store, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.audit = audit;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Items<Category> list(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), store::all));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Category add(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Category c = read(Fields.of(body), Category.NEW, 0);
        return Unique.or("NAME_IN_USE", () -> tenantTx.run(person.tenantId(), tx -> {
            UUID id = store.add(tx, person.tenantId(), c);
            audit.record(tx, person.tenantId(), person.membershipId(), "CATEGORY_ADDED", "category", id, null, c, null);
            return store.find(tx, id).orElseThrow();
        }));
    }

    @RequiresRole(Role.OWNER)
    @PatchMapping("/{id}")
    Category change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        int version = f.version();
        return Unique.or("NAME_IN_USE", () -> tenantTx.run(person.tenantId(), tx -> {
            Category now = store.find(tx, id).orElseThrow(ApiException::notFound);
            Category next = read(f, now, version);
            if (version != now.version()) {
                throw ApiException.versionChanged();
            }
            if (next.equals(now)) {
                return now;
            }
            if (!store.change(tx, next)) {
                throw ApiException.versionChanged();
            }
            audit.record(tx, person.tenantId(), person.membershipId(), "CATEGORY_CHANGED", "category", id, now, next,
                    null);
            return store.find(tx, id).orElseThrow();
        }));
    }

    private static Category read(Fields f, Category now, int version) {
        String nameEn = f.text("nameEn", now.nameEn(), 60, Need.REQUIRED);
        String nameKn = f.text("nameKn", now.nameKn(), 60, Need.OPTIONAL);
        String hsn = f.matching("hsn", now.hsn(), HSN, Need.OPTIONAL);
        WastageType type = f.choice("wastageType", now.wastageType(), WastageType.class);
        BigDecimal wastage = f.decimal("wastageValue", now.wastageValue(), 9, 3, Need.REQUIRED);
        if (type == WastageType.PERCENT && wastage != null && wastage.compareTo(ALL) > 0) {
            f.invalid("wastageValue");
        }
        BigDecimal making = f.decimal("makingRate", now.makingRate(), 12, 2, Need.REQUIRED);
        BigDecimal min = f.decimal("minMaking", now.minMaking(), 12, 2, Need.REQUIRED);
        Boolean active = f.flag("active", now.active());
        f.check();
        return new Category(now.id(), nameEn, nameKn, hsn, type, wastage, making, min, active, version);
    }
}
