package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PaymentTest extends BillingTest {

    private static String year(java.time.LocalDate day) {
        return Numbering.financialYear(day);
    }

    @Test
    void advance() {
        JsonNode o = booked();
        JsonNode p = paid(o, "CASH", "20000");
        assertThat(text(p, "payment", "number")).isEqualTo("RCP/" + year(today()) + "/0001");
        assertThat(text(p, "payment", "amount")).isEqualTo("20000.00");
        assertThat(text(p, "payment", "jobNumber")).isEqualTo("ORD-1001");
        assertThat(text(p, "payment", "businessDate")).isEqualTo(today().toString());
        assertThat(p.path("balance").path("estimated").asBoolean()).isTrue();
        assertThat(text(p, "balance", "due")).isEqualTo("98862.00");
        assertThat(due(o)).isEqualTo("98862.00");

        JsonNode second = paid(o, "UPI", "0.01", "reference", "UPI 4431");
        assertThat(text(second, "payment", "number")).endsWith("/0002");
        assertThat(text(second, "payment", "reference")).isEqualTo("UPI 4431");
        assertThat(text(second, "balance", "due")).isEqualTo("98861.99");
        assertThat(audit(shop.id())).filteredOn(a -> a.action().equals("PAYMENT_TAKEN")).hasSize(2)
                .first().satisfies(a -> assertThat(text(a.after(), "amount")).isEqualTo("20000.00"));
    }

    @Test
    void notForEveryOrder() {
        JsonNode draft = draft(item());
        refused(pay(draft, "CASH", "100"), 409, "STEP_NOT_ALLOWED");
        JsonNode o = booked();
        done(saveNew(path(o) + "/cancel", staff.token(), body(o.path("version").asInt(), "reason", "No")), 200);
        refused(pay(o, "CASH", "100"), 409, "STEP_NOT_ALLOWED");
        refused(saveNew(PAYMENTS, staff.token(), fields("jobId", UUID.randomUUID().toString(), "method", "CASH", "amount", "1")),
                404, "NOT_FOUND");
        assertThat(count("payment")).isZero();
    }

    @Test
    void badFields() {
        JsonNode o = booked();
        for (String amount : List.of("0", "-1", "1.001", "ten", "1234567890123")) {
            Response r = pay(o, "CASH", amount);
            refused(r, 400, "FIELD_INVALID");
            assertThat(r.json().path("fields").path("amount").asString("")).isEqualTo("INVALID");
        }
        refused(pay(o, "OLD_GOLD", "100"), 400, "FIELD_INVALID");
        refused(pay(o, "CASH", "100", "acknowledge", List.of("RATE_UNUSUAL")), 400, "FIELD_INVALID");
        refused(pay(o, "CASH", "100", "acknowledge", null), 400, "FIELD_INVALID");
    }

    @Test
    void moreThanTheEstimate() {
        JsonNode o = booked();
        done(pay(o, "UPI", "118862.00"), 201);
        Response asked = pay(o, "UPI", "0.01");
        refused(asked, 422, "MORE_THAN_DUE");
        assertThat(asked.json().path("params").path("canAcknowledge").asBoolean()).isTrue();
        assertThat(text(asked.json(), "params", "due")).isEqualTo("0.00");
        JsonNode p = paid(o, "UPI", "0.01", "acknowledge", List.of("MORE_THAN_DUE"));
        assertThat(text(p, "balance", "due")).isEqualTo("-0.01");
        assertThat(text(pay(o, "UPI", "5").json(), "params", "due")).isEqualTo("-0.01");
        assertThat(audit(shop.id()).getLast().after().path("confirmed").toString()).isEqualTo("[\"MORE_THAN_DUE\"]");
    }

    /** AC-14 */
    @Test
    void sentAgain() {
        JsonNode o = booked();
        UUID key = UUID.randomUUID();
        var body = fields("jobId", text(o, "id"), "method", "CASH", "amount", "20000");
        List<Response> answers = new ArrayList<>(atOnce(4, () -> save(PAYMENTS, staff.token(), key, body)));
        answers.add(save(PAYMENTS, staff.token(), key, body));
        assertThat(answers).allSatisfy(r -> done(r, 201)).extracting(Response::json).containsOnly(answers.getFirst().json());
        assertThat(count("payment")).isOne();
        assertThat(due(o)).isEqualTo("98862.00");
    }

    private List<String> listed(String query) {
        Response r = call("GET", PAYMENTS + "?" + query, staff.token(), null);
        done(r, 200);
        return each(r.json().path("items"), "amount");
    }

    @Test
    void list() {
        JsonNode first = booked();
        JsonNode other = booked();
        paid(first, "CASH", "1");
        paid(first, "UPI", "2");
        java.time.LocalDate day = today();
        nextMorning();
        paid(other, "CASH", "3");
        assertThat(listed("")).containsExactly("3.00", "2.00", "1.00");
        assertThat(listed("method=CASH")).containsExactly("3.00", "1.00");
        assertThat(listed("jobId=" + text(first, "id"))).containsExactly("2.00", "1.00");
        assertThat(listed("to=" + day)).containsExactly("2.00", "1.00");
        assertThat(listed("from=" + today())).containsExactly("3.00");
        assertThat(listed("method=CASH&from=" + day + "&to=" + day + "&jobId=" + text(first, "id"))).containsExactly("1.00");
        refused(call("GET", PAYMENTS + "?method=GOLD", staff.token(), null), 400, "FIELD_INVALID");

        List<String> seen = new ArrayList<>();
        String cursor = "";
        for (int page = 0; page < 3; page++) {
            JsonNode now = call("GET", PAYMENTS + "?limit=1" + cursor, shop.owner(), null).json();
            seen.addAll(each(now.path("items"), "amount"));
            cursor = "&cursor=" + text(now, "nextCursor");
            paid(other, "BANK", "9"); // a new one does not move the pages
        }
        assertThat(seen).containsExactly("3.00", "2.00", "1.00");
    }
}
