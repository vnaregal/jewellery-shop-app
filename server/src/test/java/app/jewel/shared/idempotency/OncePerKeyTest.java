package app.jewel.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

class OncePerKeyTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    final OncePerKey once = new OncePerKey(JSON, Clock.systemUTC());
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
        return JSON.readTree(answer(key, body, 201).getBody()).path("run").asInt();
    }

    private ResponseEntity<String> answer(String key, String body, int status) {
        return tx.run(shop, c -> once.run(c, shop, member, key, "POST /things", JSON.readTree(body), status,
                () -> Map.of("run", runs.incrementAndGet())));
    }

    @Test
    void aRepeatHasTheFirstStatus() {
        for (int status : new int[] {200, 201}) {
            String key = UUID.randomUUID().toString();
            assertThat(answer(key, "{}", status).getStatusCode().value()).isEqualTo(status);
            assertThat(answer(key, "{}", status).getStatusCode().value()).isEqualTo(status);
        }
        assertThat(runs).hasValue(2);
        assertThat(answer(UUID.randomUUID().toString(), "{}", 200).getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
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
        assertThatThrownBy(() -> tx.run(shop, c -> once.run(c, shop, member, key, "POST /things", JSON.readTree("{}"), 201,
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
