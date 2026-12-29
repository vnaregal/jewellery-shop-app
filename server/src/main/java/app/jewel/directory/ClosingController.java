package app.jewel.directory;

import app.jewel.directory.internal.Hiding;
import app.jewel.directory.internal.Merging;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Takes a customer record out of use. Only the owner may, and nothing brings it back. */
@RestController
@RequestMapping("/api/v1/customers/{id}")
class ClosingController {

    private final TenantTx tenantTx;
    private final OncePerKey once;
    private final Merging merging;
    private final Hiding hiding;

    ClosingController(TenantTx tenantTx, OncePerKey once, Merging merging, Hiding hiding) {
        this.tenantTx = tenantTx;
        this.once = once;
        this.merging = merging;
        this.hiding = hiding;
    }

    /** Keeps the customer in the path. */
    @RequiresRole(Role.OWNER)
    @PostMapping("/merge")
    ResponseEntity<String> merge(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        int version = f.version();
        UUID duplicate = f.id("duplicateId", null);
        Integer duplicateVersion = f.integer("duplicateVersion", null, 0, Integer.MAX_VALUE);
        f.check();
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /customers/" + id + "/merge", body, 200,
                () -> merging.merge(tx, person, id, version, duplicate, duplicateVersion)));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/hide")
    ResponseEntity<String> hide(@PathVariable UUID id, @RequestHeader(name = RequestKey.HEADER, required = false) String key,
            @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        int version = f.version();
        String reason = f.address("reason", null, 500, Need.OPTIONAL);
        f.check();
        if (reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /customers/" + id + "/hide", body, 200, () -> hiding.hide(tx, person, id, version, reason)));
    }
}
