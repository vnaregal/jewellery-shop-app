package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the database refuses about payments, whatever the server does. */
class PaymentRulesTest {

    private static Fixtures fx;
    private static JdbcClient owner;
    private UUID shop;
    private UUID job;
    private int next;

    @BeforeAll
    static void setUp() {
        TestDb.get().migrate();
        fx = new Fixtures();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    @BeforeEach
    void aJob() {
        shop = fx.tenant();
        job = fx.job(shop, fx.customer(shop), "ORDER");
    }

    private UUID add(String kind, String method, int direction, UUID original, String reason, UUID approvedBy) {
        return owner.sql("""
                insert into payment (tenant_id, job_id, number, kind, method, amount, direction, original_id, reason,
                    approved_by, business_date, by_member)
                values (:t, :j, :n, :k, :m, 100, :d, :o, :r, :a, current_date, :by) returning id
                """).param("t", shop).param("j", job).param("n", "N" + ++next).param("k", kind).param("m", method)
                .param("d", direction).param("o", original).param("r", reason).param("a", approvedBy)
                .param("by", fx.owner(shop)).query(UUID.class).single();
    }

    private void refused(String kind, String method, int direction, UUID original, String reason, UUID approvedBy) {
        assertThatThrownBy(() -> add(kind, method, direction, original, reason, approvedBy))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void oneReversal() {
        UUID by = fx.owner(shop);
        UUID gold = fx.payment(shop, job, "RECEIPT", "OLD_GOLD", new BigDecimal("100.00"));
        add("REFUND", "CASH", -1, gold, "Extra", by);
        add("REFUND", "CASH", -1, gold, "Extra", by);
        assertThat(add("REVERSAL", "OLD_GOLD", -1, gold, "Gold returned", by)).isNotNull();
        refused("REVERSAL", "OLD_GOLD", -1, gold, "Again", by);
    }

    @Test
    void direction() {
        UUID by = fx.owner(shop);
        UUID paid = fx.payment(shop, job, "RECEIPT", new BigDecimal("100.00"));
        refused("RECEIPT", "CASH", -1, null, null, null);
        refused("REFUND", "CASH", 1, paid, "Extra", by);
        UUID refund = add("REFUND", "CASH", -1, paid, "Extra", by);
        assertThat(add("REVERSAL", "CASH", 1, refund, "Wrong", by)).isNotNull();
    }

    @Test
    void correctionsAreComplete() {
        UUID by = fx.owner(shop);
        UUID paid = fx.payment(shop, job, "RECEIPT", new BigDecimal("100.00"));
        for (String kind : new String[] {"REFUND", "REVERSAL"}) {
            refused(kind, "CASH", -1, null, "Wrong", by);
            refused(kind, "CASH", -1, paid, null, by);
            refused(kind, "CASH", -1, paid, "Wrong", null);
        }
        refused("REFUND", "OLD_GOLD", -1, paid, "Wrong", by);
        refused("RECEIPT", "CASH", 1, paid, null, null);
    }
}
