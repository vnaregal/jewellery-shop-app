package app.jewel.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OncePerKeyTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    final OncePerKey once = new OncePerKey(JSON);
    final AtomicInteger runs = new AtomicInteger();
    TenantTx tx;
    UUID shop;
    UUID member;

    @BeforeEach
    void setUp() {
        TestDb db = TestDb.get();
        db.migrate();
        Fixtures fx = new Fixtures();
        tx = new TenantTx(db.app());
        shop = fx.tenant();
        member = fx.owner(shop);
    }

    private int run(String key, String body) {
        String answer = tx.run(shop, c -> once.run(c, shop, member, key, "POST /things", JSON.readTree(body),
                () -> Map.of("run", runs.incrementAndGet())));
        return JSON.readTree(answer).path("run").asInt();
    }

    @Test
    void theSecondRunGetsTheFirstAnswer() {
        String key = UUID.randomUUID().toString();
        assertThat(run(key, "{\"a\":1}")).isEqualTo(1);
        assertThat(run(key, "{\"a\":1}")).isEqualTo(1);
        assertThat(runs).hasValue(1);
        assertThatThrownBy(() -> run(key, "{\"a\":2}")).isInstanceOf(KeyReusedException.class);
    }

    @Test
    void failedWorkLeavesTheKeyFree() {
        String key = UUID.randomUUID().toString();
        assertThatThrownBy(() -> tx.run(shop, c -> once.run(c, shop, member, key, "POST /things", JSON.readTree("{}"),
                () -> {
                    throw new IllegalStateException("no");
                }))).isInstanceOf(IllegalStateException.class);
        assertThat(run(key, "{}")).isEqualTo(1);
    }

    @Test
    void theKeyIsNeeded() {
        for (String bad : new String[] {null, "", "x", "1-1-1-1-1"}) {
            assertThatThrownBy(() -> run(bad, "{}")).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.fields()).containsOnlyKeys("Idempotency-Key"));
        }
    }
}
