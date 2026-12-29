package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The limit is 200000 of cash: from one customer in a day, or for one job (FR-PAY-06). */
class CashLimitTest extends BillingTest {

    private JsonNode one;
    private JsonNode two;

    @BeforeEach
    void bigOrders() {
        settings("pan_limit = 9000000");
        one = big();
        two = big();
    }

    private JsonNode big() {
        return book(draft(item("grossWeight", "50")));
    }

    private void blocked(Response r, String total) {
        refused(r, 422, "CASH_LIMIT");
        assertThat(r.json().path("params").path("canAcknowledge").asBoolean(true)).isFalse();
        assertThat(text(r.json(), "params", "total")).isEqualTo(total);
        assertThat(text(r.json(), "params", "limit")).isEqualTo("200000.00");
    }

    @Test
    void reachingItCounts() {
        blocked(pay(one, "CASH", "200000"), "200000.00");
        blocked(pay(one, "CASH", "200000", "acknowledge", List.of("CASH_LIMIT")), "200000.00");
        paid(one, "UPI", "250000");
        paid(one, "CASH", "199999.99");
        blocked(pay(one, "CASH", "0.01"), "200000.00");
    }

    @Test
    void oneCustomerInADay() {
        paid(one, "CASH", "150000");
        blocked(pay(two, "CASH", "50000"), "200000.00");
        customer = fx.customer(shop.id());
        JsonNode anotherCustomers = big();
        paid(anotherCustomers, "CASH", "50000");
        nextMorning();
        paid(two, "CASH", "50000"); // another day and another job
    }

    @Test
    void oneJobOverSeveralDays() {
        paid(one, "CASH", "150000");
        nextMorning();
        blocked(pay(one, "CASH", "50000"), "200000.00");
    }

    /** A reversed payment was never received. A refunded one was. */
    @Test
    void afterCorrections() {
        JsonNode p = paid(one, "CASH", "150000");
        UUID id = UUID.fromString(text(p, "payment", "id"));
        UUID job = UUID.fromString(text(one, "id"));
        db.sql("update payment set business_date = :d where id = :id").param("d", today()).param("id", id).update();
        fx.refund(shop.id(), job, id, new BigDecimal("150000"));
        blocked(pay(one, "CASH", "50000"), "200000.00");
        db.sql("delete from payment where original_id = :id").param("id", id).update();
        fx.correction(shop.id(), job, "REVERSAL", id, "CASH", new BigDecimal("150000"));
        paid(one, "CASH", "50000");
    }

    @Test
    void onlyAWarning() {
        settings("cash_limit_action = 'WARN'");
        Response asked = pay(one, "CASH", "200000");
        refused(asked, 422, "CASH_LIMIT");
        assertThat(asked.json().path("params").path("canAcknowledge").asBoolean()).isTrue();
        assertThat(count("payment")).isZero();
        paid(one, "CASH", "200000", "acknowledge", List.of("CASH_LIMIT"));
        assertThat(audit(shop.id()).getLast().after().path("confirmed").toString()).isEqualTo("[\"CASH_LIMIT\"]");
    }

    @Test
    void twoOrdersAtTheSameMoment() {
        AtomicInteger next = new AtomicInteger();
        List<Response> answers = atOnce(2, () -> pay(next.getAndIncrement() == 0 ? one : two, "CASH", "150000"));
        assertThat(answers).extracting(r -> r.status() == 201 ? "201" : r.code()).containsExactlyInAnyOrder("201", "CASH_LIMIT");
        assertThat(count("payment")).isOne();
    }
}
