package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class BalanceViewTest {

    static Fixtures fx;
    static JdbcClient owner;

    @BeforeAll
    static void setUp() {
        TestDb.get().migrate();
        fx = new Fixtures();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static String due(UUID t, UUID job) {
        return owner.sql("select due from job_balance where tenant_id = :t and job_id = :j")
                .param("t", t).param("j", job).query(BigDecimal.class).single().toPlainString();
    }

    @Test
    void returnExampleEndsAtZero() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "SALE");
        UUID inv = fx.invoice(t, job, "SLJ/26-27/0001", bd("100000.00"));
        UUID paid = fx.payment(t, job, "RECEIPT", bd("100000.00"));
        fx.creditNote(t, inv, bd("10000.00"));
        assertThat(due(t, job)).isEqualTo("-10000.00");
        fx.refund(t, job, paid, bd("10000.00"));
        assertThat(due(t, job)).isEqualTo("0.00");
    }

    @Test
    void finalBillExample() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "ORDER");
        fx.invoice(t, job, "SLJ/26-27/0001", bd("123534.00"));
        fx.payment(t, job, "RECEIPT", "CASH", bd("20000.00"));
        fx.payment(t, job, "RECEIPT", "OLD_GOLD", bd("48000.00"));
        assertThat(due(t, job)).isEqualTo("55534.00");
    }

    @Test
    void estimateUsedBeforeInvoice() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "ORDER");
        owner.sql("update job set estimate_total = 118862.00 where tenant_id = :t and id = :j").param("t", t).param("j", job).update();
        fx.payment(t, job, "RECEIPT", bd("20000.00"));
        assertThat(due(t, job)).isEqualTo("98862.00");
    }

    @Test
    void retainedAdvanceCounts() {
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "ORDER");
        owner.sql("update job set status = 'CANCELLED', estimate_total = 0, retained_amount = 5000.00 "
                + "where tenant_id = :t and id = :j").param("t", t).param("j", job).update();
        fx.payment(t, job, "RECEIPT", bd("5000.00"));
        assertThat(due(t, job)).isEqualTo("0.00");
    }
}
