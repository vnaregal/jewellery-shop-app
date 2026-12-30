package app.jewel.directory;

import app.jewel.directory.internal.Search;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.input.Text;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SearchController {

    private final TenantTx tenantTx;
    private final Search search;

    SearchController(TenantTx tenantTx, Search search) {
        this.tenantTx = tenantTx;
        this.search = search;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/api/v1/search")
    Search.Result search(@RequestParam(required = false) String text, @AuthenticationPrincipal Principal person) {
        String typed = Text.search("text", text);
        return tenantTx.run(person.tenantId(), tx -> search.find(tx, typed));
    }
}
