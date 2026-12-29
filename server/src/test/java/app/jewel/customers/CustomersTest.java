package app.jewel.customers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CustomersTest extends HttpTest {

    @Autowired
    Customers customers;
    @Autowired
    TenantTx tx;

    /** An order is never saved for a record that somebody closes at the same moment. */
    @Test
    void newWorkWaitsForClosing() throws Exception {
        UUID shop = fx.shop();
        UUID one = fx.customer(shop);
        UUID two = fx.customer(shop);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var order = tx.run(shop, c -> {
                assertThat(customers.lockForClosing(c, List.of(two, one)).values()).allMatch(Customers.Locked::open).hasSize(2);
                var waits = pool.submit(() -> tx.runVoid(shop, other -> customers.requireOpen(other, one)));
                untilOneWaits();
                assertThat(waits.isDone()).isFalse();
                c.sql("update customer set merged_into_id = :two where id = :one").param("two", two).param("one", one).update();
                return waits;
            });
            assertThatThrownBy(() -> order.get(10, TimeUnit.SECONDS)).cause().isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.code()).isEqualTo("FIELD_INVALID"));
        }
        tx.runVoid(shop, c -> {
            customers.requireOpen(c, two);
            assertThat(customers.lockForClosing(c, List.of(one)).get(one).open()).isFalse();
        });
        assertThatThrownBy(() -> tx.runVoid(fx.shop(), c -> customers.lockForClosing(c, List.of(one, two))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    private void untilOneWaits() {
        for (int i = 0; i < 500; i++) {
            if (db.sql("select count(*) from pg_locks l join pg_stat_activity a on a.pid = l.pid "
                    + "where not l.granted and a.datname = current_database()").query(Integer.class).single() > 0) {
                return;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);
        }
        throw new AssertionError("Nobody waits");
    }
}
