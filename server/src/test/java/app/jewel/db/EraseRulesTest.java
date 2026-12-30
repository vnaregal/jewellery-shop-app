package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestTx;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Records are kept for tax. Only one function may erase the details in them, and only when they are old enough. */
class EraseRulesTest {

    private static final LocalDate OLD = LocalDate.of(2010, 6, 1);
    private static final String COPY = "{\"id\": \"7\", \"name\": \"Asha\", \"address\": \"Gokul Road\", \"pan\": \"QWXYZ1234K\"}";

    static Fixtures fx;
    static JdbcClient owner;

    @BeforeAll
    static void setUp() {
        TestDb.get().migrate();
        fx = new Fixtures();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    private final UUID shop = fx.tenant();
    private final UUID customer = fx.customer(shop);
    private final UUID job = fx.job(shop, customer, "SALE");
    private final UUID bill = bill(OLD);
    private final UUID payment = payment(OLD);

    private UUID bill(LocalDate day) {
        return owner.sql("""
                insert into invoice (tenant_id, job_id, number, financial_year, invoice_date, due_date, title, shop_copy, customer_copy,
                    customer_gstin, place_of_supply, taxable_value, cgst, sgst, round_off, total, issued_by)
                values (:t, :j, 'INV/10-11/0001', '10-11', :day, :day, 'TAX_INVOICE', '{}', cast(:copy as jsonb),
                    '29ABCDE1234F1ZW', '29', 100, 0, 0, 0, 100, :by) returning id
                """).param("t", shop).param("j", job).param("day", day).param("copy", COPY).param("by", fx.owner(shop))
                .query(UUID.class).single();
    }

    private UUID payment(LocalDate day) {
        UUID id = fx.payment(shop, job, "RECEIPT", new BigDecimal("100.00"));
        owner.sql("update payment set payer_pan = 'QWXYZ1234K', business_date = :day where id = :id").param("day", day).param("id", id).update();
        return id;
    }

    private void hide() {
        owner.sql("update customer set hidden_at = now() where id = :id").param("id", customer).update();
    }

    private List<UUID> erase(UUID as, LocalDate newest) {
        return new TenantTx(TestDb.get().app()).run(as, c -> c.sql("select erase_old_details(:d)").param("d", newest).query(UUID.class).list());
    }

    private String copy() {
        return owner.sql("select customer_copy::text || coalesce(customer_gstin, '') from invoice where id = :id").param("id", bill)
                .query(String.class).single();
    }

    @Test
    void onlyThroughTheFunction() {
        for (String change : List.of("update invoice set customer_copy = without_details(customer_copy)", "update invoice set customer_copy = '{}'",
                "update invoice set customer_gstin = null", "update payment set payer_pan = null", "update delivery set recipient = 'Hidden'",
                "update credit_note set customer_copy = '{}'")) {
            assertThatThrownBy(() -> TestTx.asApp(shop, c -> c.sql(change).update())).as(change)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
        }
        String mayRun = """
                select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                where n.nspname = 'public' and has_function_privilege('%s', p.oid, 'EXECUTE') order by 1
                """;
        assertThat(owner.sql(mayRun.formatted("jewel_app")).query(String.class).list()).containsExactly("current_tenant", "erase_old_details");
        assertThat(owner.sql(mayRun.formatted("public")).query(String.class).list()).isEmpty();
    }

    @Test
    void oldAndHidden() {
        assertThat(erase(shop, OLD)).as("not hidden").isEmpty();
        hide();
        assertThat(erase(shop, OLD.minusDays(1))).as("newer than asked for").isEmpty();
        assertThat(erase(fx.tenant(), OLD)).as("another shop").isEmpty();
        assertThat(copy()).contains("Asha");

        assertThat(erase(shop, OLD)).containsExactly(job);
        assertThat(copy()).isEqualTo("{\"id\": \"7\", \"pan\": null, \"name\": \"Hidden customer\", \"address\": null}");
        assertThat(owner.sql("select count(*) from payment where id = :id and payer_pan is null").param("id", payment)
                .query(Integer.class).single()).isOne();
        assertThat(erase(shop, OLD)).as("nothing left").isEmpty();
    }

    /** One newer entry keeps the whole order: the years count from the last one. */
    @Test
    void aNewerEntryKeepsAll() {
        hide();
        UUID newer = payment(OLD.plusDays(1));
        assertThat(erase(shop, OLD)).isEmpty();
        owner.sql("delete from payment where id = :id").param("id", newer).update();
        owner.sql("insert into delivery (tenant_id, job_id, kind, recipient, by_member, at) values (:t, :j, 'DELIVERED', 'Asha', :by, "
                + "timestamptz '2010-06-01 19:00Z')").param("t", shop).param("j", job).param("by", fx.owner(shop)).update();
        assertThat(erase(shop, OLD)).as("handed over on the next day in India").isEmpty();
        assertThat(erase(shop, OLD.plusDays(1))).containsExactly(job);
        assertThat(owner.sql("select recipient from delivery where job_id = :j").param("j", job).query(String.class).single())
                .isEqualTo("Hidden");
    }

    /** Nothing brings erased details back, so an entry that is being saved at this moment counts too. */
    @Test
    void anEntryAtTheSameMomentKeepsAll() throws Exception {
        hide();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var erasing = new TransactionTemplate(new DataSourceTransactionManager(TestDb.get().owner())).execute(status -> {
                owner.sql("select id from job where id = :id for update").param("id", job).query(UUID.class).single();
                payment(OLD.plusDays(1));
                var waits = pool.submit(() -> erase(shop, OLD));
                untilOneWaits();
                return waits;
            });
            assertThat(erasing.get(10, TimeUnit.SECONDS)).isEmpty();
        }
        assertThat(copy()).contains("Asha");
    }

    private void untilOneWaits() {
        for (int i = 0; i < 500; i++) {
            if (owner.sql("select count(*) from pg_locks l join pg_stat_activity a on a.pid = l.pid "
                    + "where not l.granted and a.datname = current_database()").query(Integer.class).single() > 0) {
                return;
            }
            LockSupport.parkNanos(10_000_000);
        }
        throw new AssertionError("Nobody waits");
    }

    @Test
    void creditNotes() {
        hide();
        UUID note = fx.creditNote(shop, bill, new BigDecimal("1.00"));
        assertThat(erase(shop, OLD)).as("the note is of today").isEmpty();
        owner.sql("update credit_note set note_date = :d, customer_copy = cast(:c as jsonb) where id = :id").param("d", OLD)
                .param("c", COPY).param("id", note).update();
        assertThat(erase(shop, OLD)).containsExactly(job);
        assertThat(owner.sql("select customer_copy::text from credit_note where id = :id").param("id", note).query(String.class).single())
                .doesNotContain("Asha", "Gokul", "QWXYZ");
    }

    /** Whatever the server asks for, seven years are kept. */
    @Test
    void neverTooEarly() {
        hide();
        LocalDate today = owner.sql("select current_date").query(LocalDate.class).single();
        assertThatThrownBy(() -> erase(shop, today.minusYears(7).plusDays(1))).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("7 years");
        assertThatThrownBy(() -> erase(shop, null)).isInstanceOf(DataAccessException.class).hasMessageContaining("7 years");
        assertThat(copy()).contains("Asha");
        assertThat(erase(shop, today.minusYears(7))).containsExactly(job);
    }

    @Test
    void onlyForAShop() {
        assertThatThrownBy(() -> JdbcClient.create(TestDb.get().app()).sql("select erase_old_details(:d)").param("d", OLD).query(UUID.class).list())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("shop");
    }

    /** The owner of the tables cannot change a bill in any other way either. */
    @Test
    void theBillStaysFrozen() {
        String gone = "customer_copy = without_details(customer_copy), customer_gstin = null";
        for (String change : List.of("customer_copy = '{}'", "customer_gstin = null", "customer_copy = without_details(customer_copy)",
                gone + ", total = 1", gone + ", status = 'CREDITED'", "customer_copy = jsonb_set(customer_copy, '{name}', '\"Usha\"')")) {
            assertThatThrownBy(() -> owner.sql("update invoice set " + change + " where id = :id").param("id", bill).update()).as(change)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("frozen");
        }
        assertThat(owner.sql("update invoice set " + gone + " where id = :id").param("id", bill).update()).isOne();
    }
}
