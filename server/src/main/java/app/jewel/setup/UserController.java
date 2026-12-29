package app.jewel.setup;

import app.jewel.audit.Audit;
import app.jewel.setup.internal.MemberStore;
import app.jewel.setup.internal.MemberStore.Member;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.error.Unique;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Items;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.People;
import app.jewel.signin.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/users")
class UserController {

    private enum ShopRole { OWNER, STAFF, GOLDSMITH }

    private final TenantTx tenantTx;
    private final MemberStore store;
    private final Members members;
    private final People people;
    private final Audit audit;

    UserController(TenantTx tenantTx, MemberStore store, Members members, People people, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.members = members;
        this.people = people;
        this.audit = audit;
    }

    /** {@code toString} leaves out the name and number, so that they cannot reach a log by accident. */
    record User(UUID id, String name, String mobile, Role role, boolean active, int version) {
        @Override
        public String toString() {
            return "User[" + id + "]";
        }
    }

    @RequiresRole(Role.OWNER)
    @GetMapping
    Items<User> list(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), tx -> {
            List<Member> all = store.all(tx);
            Map<UUID, String> mobiles = people.mobiles(tx, all.stream().map(Member::userId).toList());
            return all.stream().map(m -> user(m, mobiles)).toList();
        }));
    }

    /** {@code toString} leaves out the name, so that it cannot reach a log by accident. */
    record Goldsmith(UUID id, String name) {
        @Override
        public String toString() {
            return "Goldsmith[" + id + "]";
        }
    }

    /** Staff give out work, but cannot open the list of users with its mobile numbers. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/goldsmiths")
    Items<Goldsmith> goldsmiths(@AuthenticationPrincipal Principal person) {
        return new Items<>(tenantTx.run(person.tenantId(), tx -> members.activeGoldsmiths(tx).stream()
                .map(m -> new Goldsmith(m.id(), m.name())).toList()));
    }

    private static User user(Member m, Map<UUID, String> mobiles) {
        return new User(m.id(), m.name(), mobiles.get(m.userId()), m.role(), m.active(), m.version());
    }

    private User find(JdbcClient tx, UUID id) {
        Member m = store.find(tx, id).orElseThrow(ApiException::notFound);
        return user(m, people.mobiles(tx, List.of(m.userId())));
    }

    @RequiresRole(Role.OWNER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    User add(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        String name = f.text("name", null, 100, Need.REQUIRED);
        String mobile = f.mobile("mobile", null, Need.REQUIRED);
        ShopRole role = f.choice("role", null, ShopRole.class);
        f.check();
        return Unique.or("MOBILE_IN_USE", () -> tenantTx.run(person.tenantId(), tx -> {
            UUID id = members.add(tx, person.tenantId(), name, mobile, Role.valueOf(role.name()));
            User added = find(tx, id);
            audit.record(tx, person.tenantId(), person.membershipId(), "USER_ADDED", "membership", id, null, added, null);
            return added;
        }));
    }

    @RequiresRole(Role.OWNER)
    @PatchMapping("/{id}")
    User change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return Unique.or("MOBILE_IN_USE", () -> tenantTx.run(person.tenantId(), tx -> {
            User now = find(tx, id);
            String name = f.text("name", now.name(), 100, Need.REQUIRED);
            String mobile = f.mobile("mobile", now.mobile(), Need.REQUIRED);
            ShopRole role = f.choice("role", ShopRole.valueOf(now.role().name()), ShopRole.class);
            Boolean active = f.flag("active", now.active());
            int version = f.version();
            f.check();
            User next = new User(id, name, mobile, Role.valueOf(role.name()), active, version);
            if (version != now.version()) {
                throw ApiException.versionChanged();
            }
            if (next.equals(now)) {
                return now;
            }
            save(tx, person, now, next);
            audit.record(tx, person.tenantId(), person.membershipId(), "USER_CHANGED", "membership", id, now, next, null);
            return find(tx, id);
        }));
    }

    private void save(JdbcClient tx, Principal person, User now, User next) {
        boolean numberChanged = !next.mobile().equals(now.mobile());
        if (numberChanged && now.id().equals(person.membershipId())) {
            // A typing mistake would give the shop to a stranger. The platform administrator does this (FR-SHP-01).
            throw new ApiException(403, "NOT_ALLOWED");
        }
        boolean wasOwner = now.role() == Role.OWNER && now.active();
        boolean staysOwner = next.role() == Role.OWNER && next.active();
        if (wasOwner && !staysOwner
                && store.lockActiveOwners(tx).stream().allMatch(o -> o.id().equals(now.id()))) {
            throw new ApiException(409, "LAST_OWNER");
        }
        UUID behind = people.personFor(tx, next.mobile());
        if (numberChanged) {
            members.checkFree(tx, behind);
        }
        if (!store.change(tx, new Member(next.id(), behind, next.name(), next.role(), next.active(), next.version()))) {
            throw ApiException.versionChanged();
        }
    }

    @RequiresRole(Role.OWNER)
    @PostMapping("/{id}/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(@PathVariable UUID id, @AuthenticationPrincipal Principal person) {
        tenantTx.runVoid(person.tenantId(), tx -> {
            if (!store.signOut(tx, id)) {
                throw ApiException.notFound();
            }
            audit.record(tx, person.tenantId(), person.membershipId(), "USER_SIGNED_OUT", "membership", id, null, null,
                    null);
        });
    }
}
