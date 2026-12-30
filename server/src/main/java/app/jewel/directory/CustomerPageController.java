package app.jewel.directory;

import app.jewel.directory.internal.CustomerPages;
import app.jewel.directory.internal.CustomerPages.CustomerPage;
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

@RestController
@RequestMapping("/api/v1/customers/{id}")
class CustomerPageController {

    private final TenantTx tenantTx;
    private final CustomerPages pages;

    CustomerPageController(TenantTx tenantTx, CustomerPages pages) {
        this.tenantTx = tenantTx;
        this.pages = pages;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    CustomerPage read(@PathVariable UUID id, @AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> pages.read(tx, id));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/jobs")
    Page<CustomerPages.Row> jobs(@PathVariable UUID id, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        return tenantTx.run(person.tenantId(), tx -> pages.jobs(tx, id, cursor, size));
    }
}
