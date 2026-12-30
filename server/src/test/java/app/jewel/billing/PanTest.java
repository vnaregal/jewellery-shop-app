package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.LogCapture;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** From 200000 of cash on, a PAN or Form 97 on paper is needed. */
class PanTest extends BillingTest {

    private JsonNode order;

    @BeforeEach
    void aBigOrder() {
        settings("cash_limit = 9000000");
        order = book(draft(item("grossWeight", "50")));
    }

    @Test
    void askedAndSent() {
        try (LogCapture log = new LogCapture()) {
            paid(order, "CASH", "199999.99");
            Response asked = pay(order, "CASH", "0.01");
            refused(asked, 422, "PAN_NEEDED");
            assertThat(asked.json().path("params").path("canAcknowledge").asBoolean()).isTrue();
            assertThat(text(asked.json(), "params", "limit")).isEqualTo("200000.00");
            refused(pay(order, "CASH", "0.01", "payerPan", "ABC"), 400, "FIELD_INVALID");
            Response r = pay(order, "CASH", "0.01", "payerPan", PAN.toLowerCase());
            done(r, 201);
            assertThat(column(r.json(), "payer_pan")).isEqualTo(PAN);
            assertThat(r.body() + read(order) + call("GET", PAYMENTS, staff.token(), null).body()).doesNotContain(PAN);
            assertThat(log.lines()).noneMatch(l -> l.toUpperCase().contains(PAN));
        }
        assertThat(audit(shop.id())).noneMatch(a -> a.toString().contains(PAN))
                .last().satisfies(a -> assertThat(a.after().path("panGiven").asBoolean()).isTrue());
        assertThat(db.sql("select count(*) from customer where pan is not null and tenant_id = :t").param("t", shop.id())
                .query(Integer.class).single()).isZero();
    }

    @Test
    void onPaper() {
        JsonNode p = paid(order, "CASH", "200000", "acknowledge", List.of("PAN_NEEDED"));
        assertThat(column(p, "payer_pan")).isNull();
        assertThat(audit(shop.id()).getLast().after().path("confirmed").toString()).isEqualTo("[\"PAN_NEEDED\"]");
    }

    @Test
    void savedWithTheCustomer() {
        db.sql("update customer set pan = :p where id = :c").param("p", PAN).param("c", customer).update();
        paid(order, "CASH", "200000");
    }

    /** The person at the counter may show another card than the saved one. The bill keeps what they showed. */
    @Test
    void anotherOneOnTheBill() {
        db.sql("update customer set pan = 'ABCDE1234F' where id = :c").param("c", customer).update();
        JsonNode first = finish(order);
        billed(first, text(read(first), "balance", "billTotal"), "customerPan", PAN);
        assertThat(onBill(first)).isEqualTo(PAN);
        assertThat(audit(shop.id()).getLast().after().path("panGiven").asBoolean(false)).isTrue();
        assertThat(db.sql("select pan from customer where id = :c").param("c", customer).query(String.class).single()).isEqualTo("ABCDE1234F");

        JsonNode second = finish(book(draft(item("grossWeight", "50"))));
        billed(second, text(read(second), "balance", "billTotal"));
        assertThat(onBill(second)).isEqualTo("ABCDE1234F");
        assertThat(audit(shop.id()).getLast().after().has("panGiven")).isFalse();
    }

    private String onBill(JsonNode order) {
        return db.sql("select customer_copy ->> 'pan' from invoice where job_id = cast(:j as uuid)").param("j", text(order, "id"))
                .query(String.class).single();
    }

    @Test
    void notForUpi() {
        paid(order, "UPI", "300000");
    }

    @Test
    void bothLimits() {
        settings("cash_limit = 200000, cash_limit_action = 'WARN'");
        refused(pay(order, "CASH", "200000"), 422, "CASH_LIMIT");
        refused(pay(order, "CASH", "200000", "acknowledge", List.of("CASH_LIMIT")), 422, "PAN_NEEDED");
        refused(pay(order, "CASH", "200000", "acknowledge", List.of("PAN_NEEDED")), 422, "CASH_LIMIT");
        paid(order, "CASH", "200000", "acknowledge", List.of("CASH_LIMIT", "PAN_NEEDED"));
        assertThat(count("payment")).isOne();
    }
}
