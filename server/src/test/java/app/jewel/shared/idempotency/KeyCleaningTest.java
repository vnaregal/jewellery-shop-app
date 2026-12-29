package app.jewel.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class KeyCleaningTest extends HttpTest {

    @Autowired
    KeyCleaning cleaning;

    private UUID key(UUID shop, Duration age) {
        UUID key = UUID.randomUUID();
        db.sql("insert into request_key (tenant_id, member_id, key, route, body_hash, created_at) "
                + "values (:t, :m, :k, '/x', '\\x01', :at)").param("t", shop).param("m", fx.owner(shop)).param("k", key)
                .param("at", clock.instant().minus(age).atOffset(ZoneOffset.UTC)).update();
        return key;
    }

    private List<UUID> keys(UUID shop) {
        return db.sql("select key from request_key where tenant_id = :t").param("t", shop).query(UUID.class).list();
    }

    @Test
    void oldKeysGoInEveryShop() {
        UUID a = fx.tenant();
        UUID b = fx.tenant();
        UUID keptA = key(a, Duration.ofDays(6));
        UUID keptB = key(b, Duration.ofDays(6));
        key(a, Duration.ofDays(8));
        key(b, Duration.ofDays(8));
        cleaning.clean();
        assertThat(keys(a)).containsExactly(keptA);
        assertThat(keys(b)).containsExactly(keptB);
    }

    /** The age is counted on the server's clock, not the database's. */
    @Test
    void aSavedKeyHasTheTimeOfTheClock() {
        Shop shop = newShop();
        assertThat(save("/api/v1/customers", shop.owner(), UUID.randomUUID(), fields("name", "Kavitha")).status()).isEqualTo(201);
        assertThat(db.sql("select created_at from request_key where tenant_id = :t").param("t", shop.id())
                .query(java.time.OffsetDateTime.class).single().toInstant()).isEqualTo(clock.instant());
    }
}
