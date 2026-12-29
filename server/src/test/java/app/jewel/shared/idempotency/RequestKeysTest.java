package app.jewel.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestTx;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class RequestKeysTest {

    static Fixtures fx;
    static TenantTx tx;
    static final RequestKeys keys = new RequestKeys(java.time.Clock.systemUTC());

    @BeforeAll
    static void setUp() {
        TestDb db = TestDb.get();
        db.migrate();
        fx = new Fixtures();
        tx = new TenantTx(db.app());
    }

    private static byte[] body(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Begin begin(UUID t, UUID member, UUID key, String body) {
        return tx.run(t, c -> keys.begin(c, t, member, key, "POST /payments", body(body)));
    }

    @Test
    void freshThenReplay() {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        UUID key = UUID.randomUUID();
        tx.runVoid(t, c -> {
            assertThat(keys.begin(c, t, m, key, "POST /payments", body("a"))).isInstanceOf(Fresh.class);
            keys.complete(c, t, m, key, 201, "{\"id\":\"x\"}");
        });
        Begin again = begin(t, m, key, "a");
        assertThat(again).isInstanceOfSatisfying(Replay.class, r -> {
            assertThat(r.httpStatus()).isEqualTo(201);
            assertThat(r.responseJson()).contains("\"x\"");
        });
    }

    @Test
    void sameKeyDifferentBodyRefused() {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        UUID key = UUID.randomUUID();
        tx.runVoid(t, c -> {
            keys.begin(c, t, m, key, "POST /payments", body("a"));
            keys.complete(c, t, m, key, 201, "{}");
        });
        assertThatThrownBy(() -> begin(t, m, key, "different")).isInstanceOf(KeyReusedException.class);
    }

    @Test
    void rollbackFreesKey() {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        UUID key = UUID.randomUUID();
        assertThatThrownBy(() -> tx.runVoid(t, c -> {
            keys.begin(c, t, m, key, "POST /payments", body("a"));
            throw new IllegalStateException("work failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(begin(t, m, key, "a")).isInstanceOf(Fresh.class);
    }

    @Test
    void concurrentSameKeyRunsOnce() throws Exception {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        UUID key = UUID.randomUUID();
        TenantTx own = new TenantTx(new DriverManagerDataSource(TestDb.get().jdbcUrl(), "jewel_app", "app"));
        CountDownLatch begun = new CountDownLatch(1);
        CompletableFuture<Begin> first = CompletableFuture.supplyAsync(() -> own.run(t, c -> {
            Begin b = keys.begin(c, t, m, key, "POST /payments", body("a"));
            begun.countDown();
            sleep(800); // the work takes a while; the second request must wait for this commit
            keys.complete(c, t, m, key, 201, "{\"n\":1}");
            return b;
        }));
        assertThat(begun.await(20, TimeUnit.SECONDS)).isTrue(); // on a busy computer the second could else overtake the first
        CompletableFuture<Begin> second = CompletableFuture.supplyAsync(
                () -> own.run(t, c -> keys.begin(c, t, m, key, "POST /payments", body("a"))));
        assertThat(first.get()).isInstanceOf(Fresh.class);
        assertThat(second.get()).isInstanceOf(Replay.class);
        int rows = JdbcClient.create(TestDb.get().owner()).sql("select count(*) from request_key where tenant_id = :t")
                .param("t", t).query(Integer.class).single();
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void keyWithoutStoredAnswerIsRefusedNotRunAgain() {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        UUID key = UUID.randomUUID();
        assertThat(begin(t, m, key, "a")).isInstanceOf(Fresh.class); // work committed but complete() never called
        assertThatThrownBy(() -> begin(t, m, key, "a")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void completingAnUnknownKeyFails() {
        UUID t = fx.tenant();
        UUID m = fx.owner(t);
        assertThatThrownBy(() -> tx.runVoid(t, c -> keys.complete(c, t, m, UUID.randomUUID(), 201, "{}")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keysAreShopPrivate() {
        UUID a = fx.tenant();
        UUID b = fx.tenant();
        UUID key = UUID.randomUUID();
        tx.runVoid(a, c -> {
            keys.begin(c, a, fx.owner(a), key, "POST /payments", body("a"));
            keys.complete(c, a, fx.owner(a), key, 201, "{\"secret\":true}");
        });
        assertThat(begin(b, fx.owner(b), key, "a")).isInstanceOf(Fresh.class);
        int visibleToB = TestTx.asApp(b, c -> c.sql("select count(*) from request_key where key = :k")
                .param("k", key).query(Integer.class).single());
        assertThat(visibleToB).isEqualTo(1); // only B's own row, never A's response
        String seen = TestTx.asApp(b, c -> c.sql("select coalesce(response::text, '') from request_key where key = :k")
                .param("k", key).query(String.class).single());
        assertThat(seen).doesNotContain("secret");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
