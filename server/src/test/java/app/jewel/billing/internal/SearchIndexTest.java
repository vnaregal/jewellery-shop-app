package app.jewel.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Row level security lets an index answer only some conditions, and only for the server's account. The owner of the tables
 * sees a good plan where the server reads every bill of the shop. So this asks as the server.
 */
class SearchIndexTest {

    private static UUID shop;

    /** 3000 of each: with a few rows, reading them all is the best plan. */
    @BeforeAll
    static void aBusyShop() {
        TestDb.get().migrate();
        Fixtures fx = new Fixtures();
        JdbcClient owner = JdbcClient.create(TestDb.get().owner());
        shop = fx.tenant();
        UUID job = fx.job(shop, fx.customer(shop), "SALE");
        UUID bill = fx.invoice(shop, job, "INV/26-27/0000", new BigDecimal("100.00"));
        owner.sql("""
                insert into invoice (tenant_id, job_id, number, financial_year, invoice_date, due_date, title, shop_copy, customer_copy,
                    place_of_supply, taxable_value, cgst, sgst, round_off, total, issued_by, issued_at,
                    status, cancelled_at, cancelled_by, cancel_reason)
                select tenant_id, job_id, 'INV/26-27/' || lpad(n::text, 4, '0'), financial_year, invoice_date, due_date, title, shop_copy,
                    customer_copy, place_of_supply, taxable_value, cgst, sgst, round_off, total, issued_by, issued_at + n * interval '1 hour',
                    'CANCELLED', now(), issued_by, 'Test'
                from invoice, generate_series(1, 3000) n where id = :bill
                """).param("bill", bill).update();
        owner.sql("""
                insert into payment (tenant_id, job_id, number, kind, method, amount, direction, business_date, by_member, at)
                select tenant_id, job_id, 'RCP/26-27/' || lpad(n::text, 4, '0'), 'RECEIPT', 'UPI', 1, 1, invoice_date, issued_by,
                    issued_at + n * interval '1 hour'
                from invoice, generate_series(1, 3000) n where id = :bill
                """).param("bill", bill).update();
        owner.sql("analyze invoice, payment").update();
    }

    @ParameterizedTest
    @ValueSource(strings = {InvoiceStore.BY_NUMBER, PaymentStore.BY_NUMBER})
    void aNumberIsFoundWithTheIndex(String search) {
        String plan = new TenantTx(TestDb.get().app()).run(shop, tx -> String.join("\n", tx.sql("explain " + search)
                .param("last", "0012").param("year", null).param("letters", null).param("most", 11).query(String.class).list()));
        assertThat(plan).containsPattern("Index Cond: .*last_part = ");
    }
}
