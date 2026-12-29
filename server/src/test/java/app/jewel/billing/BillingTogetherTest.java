package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Two people use one order at the same moment. Whoever comes second sees what the first one did. */
class BillingTogetherTest extends BillingTest {

    private static List<String> results(List<Response> answers) {
        return answers.stream().map(r -> r.status() < 300 ? "ok" : r.code()).toList();
    }

    @Test
    void billedTwice() throws Exception {
        JsonNode o = finished();
        List<Response> answers = together(o, () -> bill(o, "123534.00"), () -> bill(o, "123534.00"));
        assertThat(results(answers)).containsExactlyInAnyOrder("ok", "BILL_ACTIVE");
        assertThat(count("invoice")).isOne();
    }

    @Test
    void billedAndCorrected() throws Exception {
        JsonNode o = finished();
        List<Response> answers = together(o, () -> bill(o, "123534.00"),
                () -> change(o, 0, "/complete", staff.token(), "grossWeight", "10.500"));
        assertThat(results(answers)).isIn(List.of("ok", "BILL_ACTIVE"), List.of("TOTAL_CHANGED", "ok"));
        boolean billed = answers.getFirst().status() == 201;
        assertThat(text(read(o), "balance", "billTotal")).isEqualTo(billed ? "123534.00" : "118862.00");
        assertThat(count("invoice")).isEqualTo(billed ? 1 : 0);
    }

    /** Never money on a cancelled order that nobody decided about. */
    @Test
    void paidAndCancelled() throws Exception {
        JsonNode o = booked();
        List<Response> answers = together(o, () -> pay(o, "CASH", "20000"),
                () -> saveNew(path(o) + "/cancel", staff.token(), body(o.path("version").asInt(), "reason", "No")));
        assertThat(results(answers)).isIn(List.of("ok", "OWNER_ONLY"), List.of("STEP_NOT_ALLOWED", "ok"));
        boolean paid = answers.getFirst().status() == 201;
        assertThat(text(read(o), "status")).isEqualTo(paid ? "BOOKED" : "CANCELLED");
        assertThat(due(o)).isEqualTo(paid ? "98862.00" : "0.00");
    }

    @Test
    void handedOverAndBillCancelled() throws Exception {
        JsonNode o = finished();
        JsonNode bill = billed(o, "123534.00");
        paid(o, "UPI", "123534");
        int version = read(o).path("version").asInt();
        List<Response> answers = together(o, () -> saveNew(path(o) + "/deliver", staff.token(), body(version, "recipient", "Asha")),
                () -> cancelBill(bill));
        assertThat(results(answers)).isIn(List.of("ok", "ok"), List.of("BILL_NEEDED", "ok"));
        boolean delivered = answers.getFirst().status() == 200;
        JsonNode now = read(o);
        assertThat(text(now, "status")).isEqualTo(delivered ? "DELIVERED" : "READY");
        assertThat(now.path("billNeeded").asBoolean()).isEqualTo(delivered);
    }

    @Test
    void lastPaymentTwice() throws Exception {
        JsonNode o = finished();
        billed(o, "123534.00");
        List<Response> answers = together(o, () -> pay(o, "UPI", "123534"), () -> pay(o, "UPI", "123534"));
        assertThat(results(answers)).containsExactlyInAnyOrder("ok", "MORE_THAN_DUE");
        assertThat(due(o)).isEqualTo("0.00");
    }
}
