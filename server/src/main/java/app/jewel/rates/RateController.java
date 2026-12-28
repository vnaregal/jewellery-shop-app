package app.jewel.rates;

import app.jewel.audit.Audit;
import app.jewel.rates.internal.RateStore;
import app.jewel.rates.internal.RateStore.After;
import app.jewel.rates.internal.RateStore.Entry;
import app.jewel.setup.Carat;
import app.jewel.setup.Carat.Metal;
import app.jewel.setup.Carats;
import app.jewel.setup.ShopSettings;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Items;
import app.jewel.shared.input.Page;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/rates")
class RateController {

    private final TenantTx tenantTx;
    private final RateStore store;
    private final Carats carats;
    private final ShopSettings settings;
    private final ShopDay days;
    private final Audit audit;

    RateController(TenantTx tenantTx, RateStore store, Carats carats, ShopSettings settings, ShopDay days, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.carats = carats;
        this.settings = settings;
        this.days = days;
        this.audit = audit;
    }

    /** A carat with today's rate, or with {@code entered} false and no rate. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Line(UUID caratId, Metal metal, String code, boolean entered, BigDecimal rate, Instant enteredAt) {
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/current")
    Items<Line> current(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), tx -> {
            LocalDate today = days.today(tx, person.tenantId());
            return carats.all(tx).stream().filter(Carat::active).map(c -> store.onDay(tx, c.id(), today)
                    .map(e -> new Line(c.id(), c.metal(), c.code(), true, e.rate(), e.enteredAt()))
                    .orElseGet(() -> new Line(c.id(), c.metal(), c.code(), false, null, null))).toList();
        }));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<Entry> history(@RequestParam(required = false) UUID carat,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor,
            @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        After after = Cursor.read(cursor, 2, p -> new After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        List<Entry> rows = tenantTx.run(person.tenantId(), tx -> store.history(tx, carat, from, to, after, size + 1));
        return Page.of(rows, size, e -> Cursor.write(e.enteredAt().toString(), e.id().toString()));
    }

    private record Rate(BigDecimal rate) {
    }

    /** Every entry is kept. The last one today is today's rate. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Entry enter(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        UUID caratId = f.id("caratId", null);
        BigDecimal rate = f.decimal("rate", null, 12, 2, Need.REQUIRED);
        if (rate != null && rate.signum() == 0) {
            f.invalid("rate");
        }
        Boolean confirmed = f.flag("confirmBigChange", false);
        return tenantTx.run(person.tenantId(), tx -> {
            if (person.role() == Role.STAFF && !settings.staffCanEnterRates(tx)) {
                throw new ApiException(403, "NOT_ALLOWED");
            }
            f.check();
            if (!carats.find(tx, caratId).orElseThrow(ApiException::notFound).active()) {
                throw ApiException.invalidField("caratId");
            }
            BigDecimal last = store.last(tx, caratId).map(Entry::rate).orElse(null);
            if (last != null && !confirmed && unusual(last, rate)) {
                throw new ApiException(422, "RATE_UNUSUAL", Map.of("lastRate", last));
            }
            UUID id = store.add(tx, person.tenantId(), caratId, days.today(tx, person.tenantId()), rate,
                    person.membershipId());
            audit.record(tx, person.tenantId(), person.membershipId(), "RATE_ENTERED", "daily_rate", id,
                    last == null ? null : new Rate(last), new Rate(rate), null);
            return store.find(tx, id);
        });
    }

    /** More than 10% away from the last rate, such as 1,030 typed for 10,300 (L5). */
    private static boolean unusual(BigDecimal last, BigDecimal rate) {
        return rate.subtract(last).abs().multiply(BigDecimal.TEN).compareTo(last) > 0;
    }
}
