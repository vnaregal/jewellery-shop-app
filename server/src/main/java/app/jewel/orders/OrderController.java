package app.jewel.orders;

import app.jewel.orders.internal.Handover;
import app.jewel.orders.internal.OrderFilters;
import app.jewel.orders.internal.OrderList;
import app.jewel.orders.internal.OrderReader;
import app.jewel.orders.internal.OrderRow;
import app.jewel.orders.internal.OrderView;
import app.jewel.orders.internal.Orders;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Page;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    private final TenantTx tenantTx;
    private final Orders orders;
    private final Handover handover;
    private final OrderReader reader;
    private final OrderList list;
    private final OncePerKey once;

    OrderController(TenantTx tenantTx, Orders orders, Handover handover, OrderReader reader, OrderList list, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.orders = orders;
        this.handover = handover;
        this.reader = reader;
        this.list = list;
        this.once = once;
    }

    /** Newest first. {@code overdue=false} is the same as leaving it out, and so is {@code billNeeded=false}. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<OrderRow> list(@RequestParam(required = false) String status, @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(defaultValue = "false") boolean billNeeded, @RequestParam(required = false) UUID goldsmithId, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        String wanted = OrderFilters.orderStatus(status);
        return tenantTx.run(person.tenantId(),
                tx -> list.page(tx, person, wanted, overdue, billNeeded, goldsmithId, cursor, size));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/{id}")
    OrderView read(@PathVariable UUID id, @AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> reader.read(tx, id));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    ResponseEntity<String> create(@RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /orders", body, 201, () -> reader.read(tx, orders.create(tx, person, f))));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{id}/confirm")
    ResponseEntity<String> confirm(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /orders/" + id + "/confirm", body, 200, () -> {
                    orders.confirm(tx, person, id, f);
                    return reader.read(tx, id);
                }));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{id}/cancel")
    ResponseEntity<String> cancel(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /orders/" + id + "/cancel", body, 200, () -> {
                    orders.cancelOrder(tx, person, id, f);
                    return reader.read(tx, id);
                }));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{id}/deliver")
    ResponseEntity<String> deliver(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /orders/" + id + "/deliver", body, 200, () -> {
                    handover.deliver(tx, person, id, f);
                    return reader.read(tx, id);
                }));
    }

    /** The version already stops a second save, so this needs no key. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @PatchMapping("/{id}")
    OrderView change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            orders.changeDraft(tx, person, id, f);
            return reader.read(tx, id);
        });
    }
}
