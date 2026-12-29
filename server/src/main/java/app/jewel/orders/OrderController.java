package app.jewel.orders;

import app.jewel.orders.internal.OrderReader;
import app.jewel.orders.internal.OrderView;
import app.jewel.orders.internal.Orders;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Fields;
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
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    private final TenantTx tenantTx;
    private final Orders orders;
    private final OrderReader reader;
    private final OncePerKey once;

    OrderController(TenantTx tenantTx, Orders orders, OrderReader reader, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.orders = orders;
        this.reader = reader;
        this.once = once;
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
