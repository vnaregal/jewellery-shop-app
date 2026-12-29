package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class NumberingTest {

    static Fixtures fx;
    static TenantTx tx;
    static final Numbering numbering = new Numbering();

    @BeforeAll
    static void setUp() {
        TestDb db = TestDb.get();
        db.migrate();
        fx = new Fixtures();
        tx = new TenantTx(db.app());
    }

    private long next(UUID t, DocType type, String period) {
        return tx.run(t, c -> numbering.next(c, t, type, period));
    }

    @Test
    void numbersStartAtOneAndCountUp() {
        UUID t = fx.tenant();
        assertThat(next(t, DocType.INVOICE, "26-27")).isEqualTo(1);
        assertThat(next(t, DocType.INVOICE, "26-27")).isEqualTo(2);
        assertThat(next(t, DocType.CREDIT_NOTE, "26-27")).isEqualTo(1);
    }

    @Test
    void orderRepairSaleNumbersStartAt1001AndNeverRestart() {
        UUID t = fx.tenant();
        assertThat(next(t, DocType.ORDER, "ALL")).isEqualTo(1001);
        assertThat(next(t, DocType.ORDER, "ALL")).isEqualTo(1002);
        assertThat(next(t, DocType.REPAIR, "ALL")).isEqualTo(1001);
        assertThat(next(t, DocType.SALE, "ALL")).isEqualTo(1001);
    }

    @Test
    void periodMustMatchTheDocumentType() {
        UUID t = fx.tenant();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> next(t, DocType.ORDER, "26-27"))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> next(t, DocType.INVOICE, "ALL"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void periodIsWorkedOutFromTheBusinessDate() {
        UUID t = fx.tenant();
        long inv = tx.run(t, c -> numbering.next(c, t, DocType.INVOICE, LocalDate.of(2027, 4, 1)));
        long ord = tx.run(t, c -> numbering.next(c, t, DocType.ORDER, LocalDate.of(2027, 4, 1)));
        assertThat(inv).isEqualTo(1);
        assertThat(ord).isEqualTo(1001);
        String period = JdbcClient.create(TestDb.get().owner())
                .sql("select period from number_series where tenant_id = :t and doc_type = :d")
                .param("t", t).param("d", "INVOICE").query(String.class).single();
        assertThat(period).isEqualTo("27-28");
    }

    @Test
    void financialYearBoundaries() {
        assertThat(Numbering.financialYear(LocalDate.of(2027, 3, 31))).isEqualTo("26-27");
        assertThat(Numbering.financialYear(LocalDate.of(2027, 4, 1))).isEqualTo("27-28");
        assertThat(Numbering.financialYear(LocalDate.of(2026, 12, 27))).isEqualTo("26-27");
    }

    @Test
    void newYearRestartsItsOwnCounter() {
        UUID t = fx.tenant();
        for (int i = 0; i < 5; i++) {
            next(t, DocType.INVOICE, "26-27");
        }
        assertThat(next(t, DocType.INVOICE, "27-28")).isEqualTo(1);
        assertThat(next(t, DocType.INVOICE, "26-27")).isEqualTo(6);
    }

    @Test
    void twoShopsAreIndependent() {
        UUID a = fx.tenant();
        UUID b = fx.tenant();
        assertThat(next(a, DocType.INVOICE, "26-27")).isEqualTo(1);
        assertThat(next(b, DocType.INVOICE, "26-27")).isEqualTo(1);
    }

    @Test
    void concurrentBillsGetNoGapAndNoRepeat() throws Exception {
        UUID t = fx.tenant();
        int threads = 40;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        // Each thread gets its own connection pool entry through DriverManager; the TenantTx is shared and stateless.
        TenantTx concurrent = new TenantTx(new PerCallDataSource());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final boolean fails = i % 4 == 0; // 10 of the 40 are made to fail after taking a number
            Callable<Long> job = () -> {
                start.await();
                return concurrent.run(t, c -> {
                    long n = numbering.next(c, t, DocType.INVOICE, "26-27");
                    if (fails) {
                        throw new IllegalStateException("simulated failure after taking number " + n);
                    }
                    return n;
                });
            };
            futures.add(pool.submit(job));
        }
        start.countDown();
        List<Long> saved = new ArrayList<>();
        int failed = 0;
        for (Future<Long> f : futures) {
            try {
                saved.add(f.get());
            } catch (java.util.concurrent.ExecutionException e) {
                failed++;
            }
        }
        pool.shutdown();
        Collections.sort(saved);
        assertThat(failed).isEqualTo(10);
        assertThat(saved).hasSize(30);
        assertThat(saved).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, 30).boxed().toList());
        long last = JdbcClient.create(TestDb.get().owner())
                .sql("select last_no from number_series where tenant_id = :t and doc_type = 'INVOICE' and period = '26-27'")
                .param("t", t).query(Long.class).single();
        assertThat(last).isEqualTo(30);
    }

    /** Otherwise one bill can wait until a whole busy queue has passed it, and fail at the time limit of the database. */
    @Test
    void whoComesFirstIsServedFirst() throws Exception {
        UUID t = fx.tenant();
        TenantTx concurrent = new TenantTx(new PerCallDataSource());
        JdbcClient watch = JdbcClient.create(TestDb.get().owner());
        List<Future<Long>> waiting = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(12)) {
            concurrent.run(t, first -> {
                numbering.next(first, t, DocType.INVOICE, "26-27");
                for (int i = 0; i < 12; i++) {
                    var process = new java.util.concurrent.CompletableFuture<Integer>();
                    waiting.add(pool.submit(() -> concurrent.run(t, c -> {
                        process.complete(c.sql("select pg_backend_pid()").query(Integer.class).single());
                        long n = numbering.next(c, t, DocType.INVOICE, "26-27");
                        c.sql("select pg_sleep(0.02)").query().singleRow();
                        return n;
                    })));
                    untilItWaits(watch, process.join());
                }
                return null;
            });
            List<Long> numbers = new ArrayList<>();
            for (Future<Long> f : waiting) {
                numbers.add(f.get(30, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(numbers).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(2, 13).boxed().toList());
        }
    }

    private static void untilItWaits(JdbcClient watch, int process) {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!watch.sql("select exists (select from pg_locks where pid = :p and not granted)").param("p", process)
                .query(Boolean.class).single()) {
            assertThat(System.nanoTime()).as("still not waiting").isLessThan(end);
            Thread.onSpinWait();
        }
    }

    /** A data source that opens a fresh connection per call, so 40 threads really run side by side. */
    static final class PerCallDataSource extends DriverManagerDataSource {
        PerCallDataSource() {
            super(TestDb.get().jdbcUrl(), "jewel_app", "app");
        }
    }
}
