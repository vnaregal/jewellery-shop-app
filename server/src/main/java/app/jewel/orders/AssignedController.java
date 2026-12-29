package app.jewel.orders;

import app.jewel.orders.internal.OrderFilters;
import app.jewel.orders.internal.WorkReader;
import app.jewel.orders.internal.WorkView;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Page;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The goldsmith's own work. */
@RestController
@RequestMapping("/api/v1/jobs/assigned")
class AssignedController {

    private final TenantTx tenantTx;
    private final WorkReader reader;

    AssignedController(TenantTx tenantTx, WorkReader reader) {
        this.tenantTx = tenantTx;
        this.reader = reader;
    }

    @RequiresRole(Role.GOLDSMITH)
    @GetMapping
    Page<WorkView> list(@RequestParam(required = false) String status, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        String wanted = OrderFilters.itemStatus(status);
        return tenantTx.run(person.tenantId(), tx -> reader.page(tx, person, wanted, cursor, size));
    }

    @RequiresRole(Role.GOLDSMITH)
    @GetMapping("/{itemId}")
    WorkView read(@PathVariable UUID itemId, @AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> reader.read(tx, person, itemId));
    }
}
