package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

class OrderRulesTest {

    private final JdbcClient owner = JdbcClient.create(TestDb.get().owner());
    private UUID shop;
    private UUID item;

    @BeforeEach
    void anOrder() {
        TestDb.get().migrate();
        Fixtures fx = new Fixtures();
        shop = fx.tenant();
        fx.seedAll(shop); // one item, given to one person
        item = one("select id from order_item where tenant_id = :t");
    }

    private UUID one(String sql) {
        return owner.sql(sql).param("t", shop).query(UUID.class).single();
    }

    private int change(String set) {
        return owner.sql("update order_item set " + set + " where tenant_id = :t").param("t", shop).update();
    }

    private void refused(String set) {
        assertThatThrownBy(() -> change(set)).as(set).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void oneGoldsmithAtATime() {
        String again = "insert into assignment (tenant_id, job_id, order_item_id, goldsmith_id, assigned_by) "
                + "select tenant_id, job_id, order_item_id, goldsmith_id, assigned_by from assignment "
                + "where tenant_id = :t limit 1";
        assertThatThrownBy(() -> owner.sql(again).param("t", shop).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        owner.sql("update assignment set ended_at = now() where order_item_id = :i").param("i", item).update();
        assertThat(owner.sql(again).param("t", shop).update()).isEqualTo(1);
    }

    @Test
    void readyNeedsAFinalPrice() {
        refused("status = 'READY'");
        assertThat(change("status = 'READY', final_calculation_id = (select id from price_calculation p "
                + "where p.tenant_id = order_item.tenant_id limit 1)")).isEqualTo(1);
    }

    @Test
    void aLockedRateNeedsItsDayAndTime() {
        String rateId = "locked_rate_id = (select id from daily_rate r where r.tenant_id = order_item.tenant_id limit 1)";
        refused("locked_rate = 10000");
        refused("locked_rate = 10000, locked_at = now()");
        refused("locked_rate = 10000, " + rateId);
        assertThat(change("locked_rate = 10000, locked_at = now(), " + rateId)).isEqualTo(1);
    }
}
