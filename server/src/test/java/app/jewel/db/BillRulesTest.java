package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

class BillRulesTest {

    static Fixtures fx;
    static JdbcClient owner;

    @BeforeAll
    static void setUp() {
        TestDb.get().migrate();
        fx = new Fixtures();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    private static final BigDecimal HUNDRED = new BigDecimal("100.00");

    @Test
    void secondActiveInvoiceRefused() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "SALE");
        fx.invoice(t, job, "SLJ/26-27/0001", HUNDRED);
        assertThatThrownBy(() -> fx.invoice(t, job, "SLJ/26-27/0002", HUNDRED))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void replacementAfterCancelAllowed() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "SALE");
        UUID first = fx.invoice(t, job, "SLJ/26-27/0001", HUNDRED);
        owner.sql("update invoice set status = 'CANCELLED', cancelled_at = now(), cancelled_by = :by, cancel_reason = 'typo' "
                + "where tenant_id = :t and id = :id").param("by", fx.owner(t)).param("t", t).param("id", first).update();
        fx.invoice(t, job, "SLJ/26-27/0002", HUNDRED);
        int rows = owner.sql("select count(*) from invoice where tenant_id = :t and job_id = :j")
                .param("t", t).param("j", job).query(Integer.class).single();
        assertThat(rows).isEqualTo(2);
    }

    @Test
    void issuedInvoiceAmountsFrozen() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "SALE");
        UUID inv = fx.invoice(t, job, "SLJ/26-27/0001", HUNDRED);
        assertThatThrownBy(() -> owner.sql("update invoice set total = 1.00 where tenant_id = :t and id = :id")
                .param("t", t).param("id", inv).update()).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> owner.sql("update invoice set number = 'X' where tenant_id = :t and id = :id")
                .param("t", t).param("id", inv).update()).isInstanceOf(DataAccessException.class);
        int changed = owner.sql("update invoice set status = 'CANCELLED', cancelled_at = now(), cancelled_by = :by, "
                + "cancel_reason = 'typo' where tenant_id = :t and id = :id")
                .param("by", fx.owner(t)).param("t", t).param("id", inv).update();
        assertThat(changed).isEqualTo(1);
    }

    private int set(UUID t, UUID invoice, String what) {
        return owner.sql("update invoice set " + what + " where tenant_id = :t and id = :id").param("t", t)
                .param("id", invoice).update();
    }

    /** Its number stays used for ever, so it can never come back (FR-INV-05). */
    @Test
    void cancelledForEver() {
        UUID t = fx.tenant();
        UUID inv = fx.invoice(t, fx.job(t, fx.customer(t), "SALE"), "SLJ/26-27/0001", HUNDRED);
        String by = "'" + fx.owner(t) + "'";
        for (String part : new String[] {"cancelled_by = " + by + ", cancel_reason = 'typo'",
                "cancelled_at = now(), cancel_reason = 'typo'", "cancelled_at = now(), cancelled_by = " + by}) {
            assertThatThrownBy(() -> set(t, inv, "status = 'CANCELLED', " + part)).isInstanceOf(DataIntegrityViolationException.class);
        }
        set(t, inv, "status = 'CANCELLED', cancelled_at = now(), cancelled_by = " + by + ", cancel_reason = 'typo'");
        for (String change : new String[] {"status = 'ISSUED', cancelled_at = null, cancelled_by = null, cancel_reason = null",
                "status = 'ISSUED'", "status = 'CREDITED'", "cancel_reason = 'other'"}) {
            assertThatThrownBy(() -> set(t, inv, change)).as(change).isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void creditedOnlyOnce() {
        UUID t = fx.tenant();
        UUID inv = fx.invoice(t, fx.job(t, fx.customer(t), "SALE"), "SLJ/26-27/0001", HUNDRED);
        assertThat(set(t, inv, "status = 'CREDITED'")).isEqualTo(1);
        assertThatThrownBy(() -> set(t, inv, "status = 'ISSUED'")).isInstanceOf(DataAccessException.class);
    }

    @Test
    void repairWeightReasonRequired() {
        UUID t = fx.tenant();
        fx.seedAll(t);
        // intake weight is 5.000 in the seed data
        assertThatThrownBy(() -> owner.sql("update repair set final_weight = 4.500 where tenant_id = :t")
                .param("t", t).update()).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(owner.sql("update repair set final_weight = 5.000 where tenant_id = :t").param("t", t).update()).isEqualTo(1);
        assertThat(owner.sql("update repair set final_weight = 4.500, weight_reason = 'filed down' where tenant_id = :t")
                .param("t", t).update()).isEqualTo(1);
    }

    @Test
    void duplicateNumbersRefusedWithinShopOnly() {
        UUID a = fx.tenant();
        UUID b = fx.tenant();
        UUID j1 = fx.job(a, fx.customer(a), "SALE");
        UUID j2 = fx.job(a, fx.customer(a), "SALE");
        UUID jb = fx.job(b, fx.customer(b), "SALE");
        owner.sql("update job set number = 'SAL-1001' where tenant_id = :t and id = :id").param("t", a).param("id", j1).update();
        assertThatThrownBy(() -> owner.sql("update job set number = 'SAL-1001' where tenant_id = :t and id = :id")
                .param("t", a).param("id", j2).update()).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(owner.sql("update job set number = 'SAL-1001' where tenant_id = :t and id = :id")
                .param("t", b).param("id", jb).update()).isEqualTo(1);

        UUID p1 = fx.payment(a, j1, "RECEIPT", HUNDRED);
        UUID p2 = fx.payment(a, j1, "RECEIPT", HUNDRED);
        owner.sql("update payment set number = 'RCP/26-27/0001' where tenant_id = :t and id = :id").param("t", a).param("id", p1).update();
        assertThatThrownBy(() -> owner.sql("update payment set number = 'RCP/26-27/0001' where tenant_id = :t and id = :id")
                .param("t", a).param("id", p2).update()).isInstanceOf(DataIntegrityViolationException.class);
    }
}
