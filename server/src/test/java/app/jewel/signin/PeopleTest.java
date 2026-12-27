package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PeopleTest extends HttpTest {

    @Autowired
    People people;
    @Autowired
    TenantTx tenantTx;

    private UUID personFor(UUID shop, String mobile) {
        return tenantTx.run(shop, c -> people.personFor(c, mobile));
    }

    @Test
    void addsAPersonOnlyOnce() {
        UUID shop = fx.tenant();
        String known = newMobile();
        UUID user = fx.user(known);
        assertThat(personFor(shop, known)).isEqualTo(user);
        String unknown = newMobile();
        List<UUID> ids = atOnce(10, () -> personFor(shop, unknown));
        assertThat(ids).hasSize(10).containsOnly(ids.getFirst());
        Map<UUID, String> mobiles = tenantTx.run(shop, c -> people.mobiles(c, List.of(user, ids.getFirst())));
        assertThat(mobiles).isEqualTo(Map.of(user, known, ids.getFirst(), unknown));
        Map<UUID, String> none = tenantTx.run(shop, c -> people.mobiles(c, List.of()));
        assertThat(none).isEmpty();
    }
}
