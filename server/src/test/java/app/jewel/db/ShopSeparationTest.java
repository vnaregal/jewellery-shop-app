package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.Schema;
import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestTx;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

class ShopSeparationTest {

    static Fixtures fx;
    static UUID shopA;
    static UUID shopB;

    @BeforeAll
    static void seed() {
        TestDb db = TestDb.get();
        db.migrate();
        db.resetData();
        fx = new Fixtures();
        shopA = fx.tenant();
        shopB = fx.tenant();
        fx.seedAll(shopA);
        fx.seedAll(shopB);
    }

    private static int count(JdbcClient c, String table) {
        return c.sql("select count(*) from " + table).query(Integer.class).single();
    }

    @Test
    void otherShopSeesOnlyItsOwnRows() {
        for (String table : Schema.SHOP_TABLES) {
            int own = TestTx.asApp(shopA, c -> c.sql("select count(*) from " + table + " where tenant_id = :t")
                    .param("t", shopA).query(Integer.class).single());
            int all = TestTx.asApp(shopA, c -> count(c, table));
            int foreign = TestTx.asApp(shopA, c -> c.sql("select count(*) from " + table + " where tenant_id = :t")
                    .param("t", shopB).query(Integer.class).single());
            assertThat(own).as(table + " own rows").isGreaterThanOrEqualTo(1);
            assertThat(all).as(table + " all visible rows").isEqualTo(own);
            assertThat(foreign).as(table + " foreign rows").isZero();
        }
    }

    @Test
    void unsetTenantSeesNothing() {
        for (String table : Schema.SHOP_TABLES) {
            int n = TestTx.asApp(null, c -> count(c, table));
            assertThat(n).as(table).isZero();
        }
    }

    @Test
    void writeForOtherTenantRefused() {
        assertThatThrownBy(() -> TestTx.asApp(shopB, c -> c.sql(
                "insert into customer (tenant_id, name, created_by) values (:t, 'X', :by)")
                .param("t", shopA).param("by", fx.owner(shopA)).update()))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void updateOfOtherShopsRowsChangesNothing() {
        int changed = TestTx.asApp(shopB, c -> c.sql("update customer set name = 'hacked' where tenant_id = :t")
                .param("t", shopA).update());
        assertThat(changed).isZero();
    }

    @Test
    void crossShopLinkRefusedEvenForTheOwner() {
        UUID foreignCustomer = fx.customer(shopA);
        assertThatThrownBy(() -> JdbcClient.create(TestDb.get().owner()).sql("""
                insert into job (tenant_id, type, customer_id, status, business_date, created_by)
                values (:b, 'SALE', :c, 'OPEN', current_date, :by)
                """).param("b", shopB).param("c", foreignCustomer).param("by", fx.owner(shopB)).update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void ownMembershipsVisibleBeforeAShopIsChosen() {
        UUID userId = JdbcClient.create(TestDb.get().owner())
                .sql("select app_user_id from membership where tenant_id = :t and id = :m")
                .param("t", shopA).param("m", fx.owner(shopA)).query(UUID.class).single();
        int visible = TestTx.asApp(null, userId, c -> count(c, "membership"));
        assertThat(visible).isEqualTo(1);
    }

    @Test
    void balanceViewHonoursShopSeparation() {
        int mine = TestTx.asApp(shopA, c -> count(c, "job_balance"));
        int none = TestTx.asApp(null, c -> count(c, "job_balance"));
        assertThat(mine).isEqualTo(3);
        assertThat(none).isZero();
    }
}
