package app.jewel.shared.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class TenantTxTest {

    static Fixtures fx;
    static SingleConnectionDataSource oneConnection;
    static TenantTx tx;
    static UUID shopA;
    static UUID shopB;

    @BeforeAll
    static void setUp() {
        TestDb db = TestDb.get();
        db.migrate();
        fx = new Fixtures();
        // One physical connection, reused by every transaction: the worst case for a setting that leaks.
        oneConnection = new SingleConnectionDataSource(db.jdbcUrl(), "jewel_app", "app", true);
        tx = new TenantTx(oneConnection);
        shopA = fx.tenant();
        shopB = fx.tenant();
        fx.customer(shopA);
        fx.customer(shopB);
    }

    @AfterAll
    static void close() {
        oneConnection.destroy();
    }

    private static int customers(JdbcClient c) {
        return c.sql("select count(*) from customer").query(Integer.class).single();
    }

    @Test
    void onlyOwnTenantRowsVisible() {
        int a = tx.run(shopA, TenantTxTest::customers);
        int b = tx.run(shopB, TenantTxTest::customers);
        assertThat(a).isEqualTo(1);
        assertThat(b).isEqualTo(1);
    }

    @Test
    void tenantDoesNotLeak() {
        tx.run(shopA, TenantTxTest::customers);
        JdbcClient plain = JdbcClient.create(oneConnection);
        String setting = plain.sql("select coalesce(current_setting('app.tenant_id', true), '')").query(String.class).single();
        assertThat(setting).isEmpty();
        assertThat(customers(plain)).isZero();
    }

    @Test
    void rollbackOnError() {
        int before = JdbcClient.create(TestDb.get().owner()).sql("select count(*) from customer where tenant_id = :t")
                .param("t", shopA).query(Integer.class).single();
        assertThatThrownBy(() -> tx.runVoid(shopA, c -> {
            c.sql("insert into customer (tenant_id, name, created_by) values (:t, 'Temp', :by)")
                    .param("t", shopA).param("by", fx.owner(shopA)).update();
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        int after = JdbcClient.create(TestDb.get().owner()).sql("select count(*) from customer where tenant_id = :t")
                .param("t", shopA).query(Integer.class).single();
        assertThat(after).isEqualTo(before);
    }

    @Test
    void nestedRunIsRefused() {
        assertThatThrownBy(() -> tx.runVoid(shopA, c -> tx.runVoid(shopB, inner -> customers(inner))))
                .isInstanceOf(org.springframework.transaction.TransactionException.class);
    }

    @Test
    void writesRefusedForAnotherTenant() {
        assertThatThrownBy(() -> tx.runVoid(shopA, c -> c.sql(
                "insert into customer (tenant_id, name, created_by) values (:t, 'X', :by)")
                .param("t", shopB).param("by", fx.owner(shopB)).update()))
                .isInstanceOf(DataAccessException.class);
    }
}
