package app.jewel.billing;

import app.jewel.billing.internal.Bill;
import app.jewel.billing.internal.BillView;
import app.jewel.billing.internal.InvoiceStore;
import app.jewel.billing.internal.InvoiceStore.After;
import app.jewel.billing.internal.InvoiceStore.Filter;
import app.jewel.billing.internal.Invoices;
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
@RequestMapping("/api/v1/invoices")
class InvoiceController {

    private static final List<String> STATUSES = List.of("ISSUED", "CANCELLED", "CREDITED");

    private final TenantTx tenantTx;
    private final Invoices invoices;
    private final InvoiceStore store;
    private final OncePerKey once;

    InvoiceController(TenantTx tenantTx, Invoices invoices, InvoiceStore store, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.invoices = invoices;
        this.store = store;
        this.once = once;
    }

    /** Newest first. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<BillView.Row> list(@RequestParam(required = false) UUID jobId,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        if (status != null && !STATUSES.contains(status)) {
            throw ApiException.invalidField("status");
        }
        After after = Cursor.read(cursor, 2, p -> new After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        return tenantTx.run(person.tenantId(), tx -> {
            Page<Bill> page = Page.of(store.newest(tx, new Filter(jobId, from, to, status), after, size + 1), size,
                    b -> Cursor.write(b.issuedAt().toString(), b.id().toString()));
            return new Page<>(invoices.rows(tx, page.items()), page.nextCursor());
        });
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/{id}")
    BillView read(@PathVariable UUID id, @AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> invoices.view(tx, id));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    ResponseEntity<String> issue(@RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /invoices", body, 201, () -> invoices.view(tx, invoices.issue(tx, person, f))));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/{id}/cancel")
    ResponseEntity<String> cancel(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /invoices/" + id + "/cancel", body, 200, () -> {
                    invoices.cancel(tx, person, id, f);
                    return invoices.view(tx, id);
                }));
    }
}
