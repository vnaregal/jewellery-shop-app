package app.jewel.setup;

import app.jewel.setup.internal.MemberStore;
import app.jewel.setup.internal.MemberStore.Member;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.People;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Who works in a shop. Call these inside that shop's transaction. */
@Component
public class Members {

    public record Owner(UUID id, String name) {
    }

    private final MemberStore store;
    private final People people;

    Members(MemberStore store, People people) {
        this.store = store;
        this.people = people;
    }

    /** {@code mobile} is as {@code Mobile.normalise} writes it. */
    public UUID addOwner(JdbcClient tx, UUID tenantId, String name, String mobile) {
        return add(tx, tenantId, name, mobile, Role.OWNER);
    }

    UUID add(JdbcClient tx, UUID tenantId, String name, String mobile, Role role) {
        UUID person = people.personFor(tx, mobile);
        checkFree(tx, person);
        return store.add(tx, tenantId, person, name, role);
    }

    /**
     * Gives this place in the shop to the person with another number. The old number loses this shop on its next
     * request; its other shops do not change. Returns the old number, or nothing when it is the one they already have.
     */
    public Optional<String> moveToNumber(JdbcClient tx, UUID memberId, String mobile) {
        Member now = store.find(tx, memberId).orElseThrow(ApiException::notFound);
        UUID person = people.personFor(tx, mobile);
        if (person.equals(now.userId())) {
            return Optional.empty();
        }
        checkFree(tx, person);
        if (!store.change(tx, new Member(now.id(), person, now.name(), now.role(), now.active(), now.version()))) {
            throw ApiException.versionChanged();
        }
        return Optional.of(people.mobiles(tx, List.of(now.userId())).get(now.userId()));
    }

    public List<Owner> activeOwners(JdbcClient tx) {
        return store.lockActiveOwners(tx).stream().map(m -> new Owner(m.id(), m.name())).toList();
    }

    /** Those who can be given work, by name. */
    List<Owner> activeGoldsmiths(JdbcClient tx) {
        return store.all(tx).stream().filter(m -> m.role() == Role.GOLDSMITH && m.active())
                .sorted(Comparator.comparing(Member::name).thenComparing(Member::id)).map(m -> new Owner(m.id(), m.name())).toList();
    }

    /** Work can be given only to a goldsmith who still works here. */
    public void requireActiveGoldsmith(JdbcClient tx, UUID id) {
        Member m = store.find(tx, id).orElseThrow(ApiException::notFound);
        if (m.role() != Role.GOLDSMITH || !m.active()) {
            throw ApiException.invalidField("goldsmithId");
        }
    }

    /** The names of these people, also of those who left. */
    public Map<UUID, String> names(JdbcClient tx, Collection<UUID> ids) {
        return store.all(tx).stream().filter(m -> ids.contains(m.id())).collect(Collectors.toMap(Member::id, Member::name));
    }

    /** A person has one place in a shop, also after they were deactivated. */
    void checkFree(JdbcClient tx, UUID person) {
        store.ofPerson(tx, person).ifPresent(m -> {
            throw new ApiException(409, "MOBILE_IN_USE", Map.of("userId", m.id(), "active", m.active()));
        });
    }
}
