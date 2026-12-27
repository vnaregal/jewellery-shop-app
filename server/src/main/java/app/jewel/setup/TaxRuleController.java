package app.jewel.setup;

import app.jewel.audit.Audit;
import app.jewel.setup.TaxRules.Component;
import app.jewel.setup.TaxRules.Part;
import app.jewel.setup.TaxRules.WorkType;
import app.jewel.setup.internal.TaxRuleStore;
import app.jewel.setup.internal.TaxRuleStore.Rule;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Items;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/settings/tax-rules")
class TaxRuleController {

    private static final BigDecimal ALL = new BigDecimal("100");

    private final TenantTx tenantTx;
    private final TaxRuleStore store;
    private final ShopDay days;
    private final Audit audit;

    TaxRuleController(TenantTx tenantTx, TaxRuleStore store, ShopDay days, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.days = days;
        this.audit = audit;
    }

    /** {@code inForce} is true for the rule that counts today. */
    record TaxRule(UUID id, WorkType workType, Component component, BigDecimal gstRate, LocalDate effectiveFrom,
            boolean inForce) {
    }

    private record Added(WorkType workType, Component component, BigDecimal gstRate, LocalDate effectiveFrom) {
    }

    @RequiresRole(Role.OWNER)
    @GetMapping
    Items<TaxRule> list(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), tx -> rules(tx, days.today(tx, person.tenantId()))));
    }

    private List<TaxRule> rules(JdbcClient tx, LocalDate today) {
        Set<Part> seen = EnumSet.noneOf(Part.class);
        List<TaxRule> out = new ArrayList<>();
        for (Rule r : store.newestFirst(tx)) {
            boolean inForce = !r.effectiveFrom().isAfter(today) && seen.add(r.part());
            out.add(new TaxRule(r.id(), r.part().workType(), r.part().component(), r.gstRate(), r.effectiveFrom(),
                    inForce));
        }
        return out;
    }

    @RequiresRole(Role.OWNER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TaxRule add(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        WorkType workType = f.choice("workType", null, WorkType.class);
        Component component = f.choice("component", null, Component.class);
        BigDecimal rate = f.decimal("gstRate", null, 3, 2, Need.REQUIRED);
        LocalDate from = f.date("effectiveFrom", null);
        Part part = Part.of(workType, component);
        if (workType != null && component != null && part == null) {
            f.invalid("component");
        }
        if (rate != null && rate.compareTo(ALL) > 0) {
            f.invalid("gstRate");
        }
        f.check();
        return tenantTx.run(person.tenantId(), tx -> {
            LocalDate today = days.today(tx, person.tenantId());
            if (from.isBefore(today)) {
                throw new ApiException(400, "DATE_IN_PAST");
            }
            UUID id = store.add(tx, person.tenantId(), part, rate, from);
            audit.record(tx, person.tenantId(), person.membershipId(), "TAX_RULE_ADDED", "tax_rule", id, null,
                    new Added(workType, component, rate, from), null);
            return rules(tx, today).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
        });
    }
}
