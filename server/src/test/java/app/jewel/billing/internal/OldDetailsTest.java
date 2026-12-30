package app.jewel.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.billing.BillingTest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Sales of January 2007. Their year ended on 31 March 2007, so with 8 years they are due on 1 April 2015. */
class OldDetailsTest extends BillingTest {

    private static final Instant SALE = Instant.parse("2007-01-15T06:00:00Z");
    private static final Instant LAST_EVENING = Instant.parse("2015-03-31T18:00:00Z");
    private static final Instant DUE = Instant.parse("2015-03-31T18:31:00Z"); // 00:01 on 1 April in India

    @Autowired
    OldDetails old;

    private Duration moved = Duration.ZERO;

    private void at(Instant time) {
        Duration by = Duration.between(clock.instant(), time);
        moved = moved.plus(by);
        later(by);
    }

    @BeforeEach
    void longAgo() {
        db.sql("update subscription set starts_on = date '2000-01-01' where tenant_id = :t").param("t", shop.id()).update();
        db.sql("update tax_rule set effective_from = date '2000-01-01' where tenant_id = :t").param("t", shop.id()).update();
        settings("pan_limit = 1000, bill_prefix = 'INV'");
        db.sql("update customer set name = 'Asha', mobile = '+919812345670', state_code = '29' where id = :c").param("c", customer).update();
        at(SALE);
        rate("22K", "10000");
    }

    @AfterEach
    void backToToday() {
        clock.advance(moved.negated());
    }

    /** Billed, paid in cash with a PAN and by UPI, and handed over. */
    private JsonNode sale() {
        JsonNode order = finished();
        billed(order, "123534.00", "customerPan", PAN);
        paid(order, "CASH", "5000", "payerPan", PAN);
        paid(order, "UPI", "118534");
        done(deliver(order, staff.token()), 200);
        return order;
    }

    private void hide() {
        db.sql("update customer set hidden_at = now(), name = 'Hidden customer', mobile = null, address = null, state_code = null "
                + "where id = :c").param("c", customer).update();
    }

    /** What the records of this shop say, without what may be erased. */
    private List<String> accounts() {
        return db.sql("""
                select (to_jsonb(i) - 'customer_copy' - 'customer_gstin')::text from invoice i where tenant_id = :t
                union all select to_jsonb(l)::text from invoice_line l where tenant_id = :t
                union all select (to_jsonb(p) - 'payer_pan')::text from payment p where tenant_id = :t
                union all select (to_jsonb(d) - 'recipient')::text from delivery d where tenant_id = :t
                union all select to_jsonb(j)::text from job j where tenant_id = :t order by 1
                """).param("t", shop.id()).query(String.class).list();
    }

    private int withDetails() {
        return db.sql("""
                select (select count(*) from invoice where tenant_id = :t and customer_copy::text ~ 'Asha|Temple|98123|QWXYZ')
                     + (select count(*) from payment where tenant_id = :t and payer_pan is not null)
                     + (select count(*) from delivery where tenant_id = :t and recipient ~ 'Asha')
                """).param("t", shop.id()).query(Integer.class).single();
    }

    private List<Audited> erased() {
        return audit(shop.id()).stream().filter(a -> a.action().equals("DETAILS_ERASED")).toList();
    }

    @Test
    void onTheDayTheyAreDue() {
        JsonNode order = sale();
        hide();
        at(LAST_EVENING);
        old.clean();
        assertThat(withDetails()).isEqualTo(3);

        at(DUE);
        List<String> before = accounts();
        old.clean();
        assertThat(withDetails()).isZero();
        assertThat(accounts()).isEqualTo(before);
        assertThat(erased()).singleElement().satisfies(a -> {
            assertThat(a.entity()).isEqualTo("job");
            assertThat(a.entityId()).hasToString(text(order, "id"));
            assertThat(a.byMember()).isEqualTo(new UUID(0, 0));
            assertThat(a.before()).isEmpty();
            assertThat(a.after()).isEmpty();
        });
        JsonNode bill = call("GET", INVOICES + "/" + text(read(order), "bill", "id"), staff.token(), null).json();
        assertThat(text(bill, "customer", "name")).isEqualTo("Hidden customer");
        assertThat(text(bill, "customer", "address")).isNull();
        assertThat(text(bill, "total")).isEqualTo("123534.00");
        assertThat(text(read(order), "delivery", "recipient")).isEqualTo("Hidden");

        old.clean();
        assertThat(erased()).hasSize(1);
    }

    @Test
    void notHidden() {
        sale();
        at(DUE.plus(Duration.ofDays(3000)));
        old.clean();
        assertThat(withDetails()).isEqualTo(3);
        assertThat(erased()).isEmpty();
    }

    /** The years count from the last entry, also for the bill that was cancelled long before. */
    @Test
    void aNewerEntryAndACancelledBill() {
        JsonNode order = sale();
        done(cancelBill(UUID.fromString(text(read(order), "bill", "id"))), 200);
        billed(order, "123534.00", "customerPan", PAN);
        at(Instant.parse("2007-04-02T06:00:00Z"));
        String upi = db.sql("select id::text from payment where job_id = cast(:j as uuid) and method = :m").param("j", text(order, "id"))
                .param("m", "UPI").query(String.class).single();
        done(saveNew(PAYMENTS + "/" + upi + "/reverse", shop.owner(), fields("reason", "Bounced")), 201);
        hide();
        at(DUE);
        old.clean();
        assertThat(withDetails()).isEqualTo(4);
        at(DUE.plus(Duration.ofDays(366)));
        old.clean();
        assertThat(withDetails()).isZero();
        assertThat(erased()).hasSize(1);
    }

    /** More than one step, and a shop whose turn fails does not stop the others. */
    @Test
    void everyShop() {
        for (int i = 0; i < 501; i++) {
            UUID job = fx.job(shop.id(), customer, "ORDER");
            UUID payment = fx.payment(shop.id(), job, "RECEIPT", new java.math.BigDecimal("1.00"));
            db.sql("update payment set payer_pan = :pan, business_date = date '2007-01-15' where id = :id").param("pan", PAN)
                    .param("id", payment).update();
        }
        hide();
        UUID broken = fx.tenant();
        db.sql("update tenant set timezone = 'Nowhere/Land' where id = :t").param("t", broken).update();
        at(DUE);
        try {
            old.clean();
        } finally {
            db.sql("update tenant set timezone = 'Asia/Kolkata' where id = :t").param("t", broken).update();
        }
        assertThat(withDetails()).isZero();
        assertThat(erased()).hasSize(501);
    }

    @ParameterizedTest
    @CsvSource({"2035-03-31, 8, 2026-03-31", "2035-04-01, 8, 2027-03-31", "2036-01-01, 8, 2027-03-31", "2035-04-01, 7, 2028-03-31"})
    void lastDay(LocalDate today, int years, LocalDate last) {
        assertThat(OldDetails.lastDay(today, years)).isEqualTo(last);
    }

    @Test
    void yearsAllowed() {
        for (int wrong : new int[] {6, 31, 0, -8}) {
            assertThatThrownBy(() -> OldDetails.checked(wrong)).as("" + wrong).hasMessageContaining("jewel.records.keep-years");
        }
        assertThat(Map.of(7, OldDetails.checked(7), 30, OldDetails.checked(30))).isEqualTo(Map.of(7, 7, 30, 30));
    }
}
