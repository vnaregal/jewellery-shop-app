package app.jewel.orders;

import app.jewel.orders.internal.OrderReader;
import app.jewel.orders.internal.OrderView;
import app.jewel.orders.internal.Orders;
import app.jewel.orders.internal.WorkReader;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** The items of a booked order. Every answer is the whole order, so that the app also has its new status and total. */
@RestController
@RequestMapping("/api/v1/orders/{id}/items")
class ItemController {

    private final TenantTx tenantTx;
    private final Orders orders;
    private final OrderReader reader;
    private final WorkReader work;
    private final OncePerKey once;

    ItemController(TenantTx tenantTx, Orders orders, OrderReader reader, WorkReader work, OncePerKey once) {
        this.tenantTx = tenantTx;
        this.orders = orders;
        this.reader = reader;
        this.work = work;
        this.once = once;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping
    ResponseEntity<String> add(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /orders/" + id + "/items", body, 201, () -> {
                    orders.addItem(tx, person, id, f);
                    return reader.read(tx, id);
                }));
    }

    /** The version already stops a second save, so this needs no key. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @PatchMapping("/{itemId}")
    OrderView change(@PathVariable UUID id, @PathVariable UUID itemId, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            orders.changeDetails(tx, person, id, itemId, f);
            return reader.read(tx, id);
        });
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{itemId}/estimates")
    ResponseEntity<String> estimate(@PathVariable UUID id, @PathVariable UUID itemId,
            @RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        return once(id, itemId, "estimates", key, body, person, orders::estimate);
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{itemId}/cancel")
    ResponseEntity<String> cancel(@PathVariable UUID id, @PathVariable UUID itemId,
            @RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        return once(id, itemId, "cancel", key, body, person, orders::cancelItem);
    }

    /** The version stops a second save, so this needs no key. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{itemId}/assign")
    OrderView assign(@PathVariable UUID id, @PathVariable UUID itemId, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            orders.assign(tx, person, id, itemId, f);
            return reader.read(tx, id);
        });
    }

    /** A goldsmith gets the work, never the order. */
    @RequiresRole({Role.OWNER, Role.STAFF, Role.GOLDSMITH})
    @PostMapping("/{itemId}/progress")
    ResponseEntity<String> progress(@PathVariable UUID id, @PathVariable UUID itemId,
            @RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            // Before the key, so that an old key shows nothing once somebody else has the item.
            orders.requireHis(tx, person, itemId);
            return once.run(tx, person.tenantId(), person.membershipId(), key, route(id, itemId, "progress"), body, 200, () -> {
                orders.progress(tx, person, id, itemId, f);
                return person.role() == Role.GOLDSMITH ? work.read(tx, person, itemId) : reader.read(tx, id);
            });
        });
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/{itemId}/complete")
    ResponseEntity<String> complete(@PathVariable UUID id, @PathVariable UUID itemId,
            @RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        return once(id, itemId, "complete", key, body, person, orders::complete);
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/{itemId}/reprice")
    ResponseEntity<String> reprice(@PathVariable UUID id, @PathVariable UUID itemId,
            @RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        return once(id, itemId, "reprice", key, body, person, orders::reprice);
    }

    private static String route(UUID id, UUID itemId, String call) {
        return "POST /orders/" + id + "/items/" + itemId + "/" + call;
    }

    private interface Change {
        void run(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f);
    }

    private ResponseEntity<String> once(UUID id, UUID itemId, String call, String key, JsonNode body, Principal person,
            Change change) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                route(id, itemId, call), body, 200, () -> {
                    change.run(tx, person, id, itemId, f);
                    return reader.read(tx, id);
                }));
    }
}
