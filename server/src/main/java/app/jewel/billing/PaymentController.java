package app.jewel.billing;

import app.jewel.billing.internal.Payment;
import app.jewel.billing.internal.PaymentStore;
import app.jewel.billing.internal.PaymentStore.After;
import app.jewel.billing.internal.PaymentStore.Filter;
import app.jewel.billing.internal.PaymentView;
import app.jewel.billing.internal.Payments;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Page;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

    private static final List<String> METHODS = List.of("CASH", "UPI", "CARD", "BANK", "OLD_GOLD");

    private final TenantTx tenantTx;
    private final Payments payments;
    private final PaymentStore store;
    private final OncePerKey once;

    PaymentController(TenantTx tenantTx, Payments payments, PaymentStore store, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.payments = payments;
        this.store = store;
        this.once = once;
    }

    /** Newest first, with old gold, refunds and reversals. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<PaymentView> list(@RequestParam(required = false) UUID jobId,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(required = false) String method, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        if (method != null && !METHODS.contains(method)) {
            throw ApiException.invalidField("method");
        }
        After after = Cursor.read(cursor, 2, p -> new After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        return tenantTx.run(person.tenantId(), tx -> {
            Page<Payment> page = Page.of(store.newest(tx, new Filter(jobId, from, to, method), after, size + 1), size,
                    p -> Cursor.write(p.at().toString(), p.id().toString()));
            return new Page<>(payments.views(tx, page.items()), page.nextCursor());
        });
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    ResponseEntity<String> receive(@RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /payments", body, 201, () -> payments.taken(tx, payments.receive(tx, person, f))));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/{id}/refund")
    ResponseEntity<String> refund(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /payments/" + id + "/refund", body, 201, () -> payments.refund(tx, person, id, f)));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/{id}/reverse")
    ResponseEntity<String> reverse(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /payments/" + id + "/reverse", body, 201, () -> payments.reverse(tx, person, id, f)));
    }
}
