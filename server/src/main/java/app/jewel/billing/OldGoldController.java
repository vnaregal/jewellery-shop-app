package app.jewel.billing;

import app.jewel.billing.internal.OldGold;
import app.jewel.billing.internal.OldGoldStore;
import app.jewel.billing.internal.OldGoldStore.Filter;
import app.jewel.billing.internal.OldGoldStore.Row;
import app.jewel.billing.internal.OldGoldView;
import app.jewel.billing.internal.PaymentStore.After;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Page;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/old-gold")
class OldGoldController {

    private final TenantTx tenantTx;
    private final OldGold oldGold;
    private final OldGoldStore store;
    private final OncePerKey once;

    OldGoldController(TenantTx tenantTx, OldGold oldGold, OldGoldStore store, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.oldGold = oldGold;
        this.store = store;
        this.once = once;
    }

    /** Newest first. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<OldGoldView> list(@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID caratId, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        After after = Cursor.read(cursor, 2, p -> new After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        return tenantTx.run(person.tenantId(), tx -> {
            Page<Row> page = Page.of(store.newest(tx, new Filter(from, to, caratId), after, size + 1), size,
                    r -> Cursor.write(r.payment().at().toString(), r.payment().id().toString()));
            return new Page<>(oldGold.views(tx, page.items()), page.nextCursor());
        });
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    ResponseEntity<String> take(@RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /old-gold", body, 201, () -> oldGold.take(tx, person, f)));
    }
}
