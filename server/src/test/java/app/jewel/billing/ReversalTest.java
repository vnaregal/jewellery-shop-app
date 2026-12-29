package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ReversalTest extends BillingTest {

    @Test
    void onceAndInFull() {
        JsonNode o = booked();
        JsonNode p = paid(o, "CASH", "20000");
        refused(saveNew(PAYMENTS + "/" + idOf(p) + "/reverse", staff.token(), fields("reason", "No")), 403, "NOT_ALLOWED");
        refused(saveNew(PAYMENTS + "/" + idOf(p) + "/reverse", shop.owner(), fields()), 422, "REASON_NEEDED");
        List<Response> answers = atOnce(2, () -> reverse(p));
        assertThat(answers).extracting(r -> r.status() == 201 ? "201" : r.code())
                .containsExactlyInAnyOrder("201", "ALREADY_REVERSED");
        JsonNode r = answers.stream().filter(a -> a.status() == 201).findFirst().orElseThrow().json();
        assertThat(text(r, "payments", "0", "number")).isEqualTo("RFD/" + Numbering.financialYear(today()) + "/0001");
        assertThat(text(r, "payments", "0", "amount")).isEqualTo("20000.00");
        assertThat(text(r, "payments", "0", "method")).isEqualTo("CASH");
        assertThat(text(r, "balance", "due")).isEqualTo("118862.00");
        assertThat(audit(shop.id()).getLast().action()).isEqualTo("PAYMENT_REVERSED");
        JsonNode list = call("GET", PAYMENTS, staff.token(), null).json().path("items");
        assertThat(each(list, "reversed")).containsExactly("false", "true");
        refused(reverse(r), 409, "STEP_NOT_ALLOWED");
    }

    @Test
    void withARefund() {
        JsonNode o = booked();
        JsonNode p = paid(o, "UPI", "130000", "acknowledge", List.of("MORE_THAN_DUE"));
        JsonNode refund = refund(p, "11138", "CASH").json();
        refused(reverse(p), 409, "HAS_REFUND");
        assertThat(text(reverse(refund).json(), "balance", "due")).isEqualTo("-11138.00");
        assertThat(text(reverse(p).json(), "balance", "due")).isEqualTo("118862.00");
    }

    /** The reversed refund is free again, and so is the payment it came from. */
    @Test
    void refundedAgain() {
        JsonNode o = booked();
        JsonNode p = paid(o, "UPI", "130000", "acknowledge", List.of("MORE_THAN_DUE"));
        done(reverse(refund(p, "11138", "CASH").json()), 201);
        assertThat(text(refund(p, "11138", "BANK").json(), "balance", "due")).isEqualTo("0.00");
    }

    /** The shop hands back the gold itself (LLD question L4). */
    @Test
    void goldReturned() {
        JsonNode o = booked();
        JsonNode g = gold(o, staff.token()).json();
        assertThat(text(reverse(g).json(), "balance", "due")).isEqualTo("118862.00");
        JsonNode list = call("GET", OLD_GOLD, staff.token(), null).json().path("items");
        assertThat(each(list, "givenBack")).containsExactly("true");
    }

    @Test
    void afterHandover() {
        JsonNode o = sold();
        JsonNode p = call("GET", PAYMENTS + "?jobId=" + text(o, "id"), staff.token(), null).json().path("items").path(0);
        Response r = saveNew(PAYMENTS + "/" + text(p, "id") + "/reverse", shop.owner(), fields("reason", "Cheque bounced"));
        done(r, 201);
        assertThat(text(r.json(), "balance", "due")).isEqualTo("123534.00");
        assertThat(text(read(o), "status")).isEqualTo("DELIVERED");
        paid(o, "UPI", "123534");
    }
}
