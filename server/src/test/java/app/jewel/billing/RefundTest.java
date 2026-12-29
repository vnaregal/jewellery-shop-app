package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RefundTest extends BillingTest {

    /** A large advance, and then one of the two ornaments is cancelled. */
    @Test
    void afterAnItemWasCancelled() {
        JsonNode o = book(draft(item(), item()));
        JsonNode first = paid(o, "UPI", "100000");
        JsonNode second = paid(o, "CARD", "100000");
        done(change(o, 1, "/cancel", staff.token(), "reason", "Only one"), 200);
        o = finish(read(o));
        assertThat(text(billed(o, "123534.00"), "balance", "due")).isEqualTo("-76466.00");
        done(deliver(o, staff.token()), 200);
        JsonNode r = refund(first, "76466", "BANK").json();
        assertThat(text(r, "balance", "due")).isEqualTo("0.00");
        assertThat(r.path("payments")).singleElement().satisfies(p -> {
            assertThat(text(p, "number")).isEqualTo("RFD/" + Numbering.financialYear(today()) + "/0001");
            assertThat(text(p, "kind")).isEqualTo("REFUND");
            assertThat(text(p, "method")).isEqualTo("BANK");
            assertThat(p.path("direction").asInt()).isEqualTo(-1);
            assertThat(text(p, "originalId")).isEqualTo(idOf(first));
            assertThat(text(p, "reason")).isEqualTo("Paid too much");
        });
        assertThat(audit(shop.id()).getLast()).satisfies(a -> {
            assertThat(a.action()).isEqualTo("REFUNDED");
            assertThat(a.byMember()).isEqualTo(shop.ownerId());
        });
        refused(refund(second, "0.01", "BANK"), 422, "REFUND_TOO_HIGH");
    }

    private JsonNode overpaid(JsonNode order, String method, String amount) {
        return paid(order, method, amount, "acknowledge", List.of("MORE_THAN_DUE"));
    }

    /** The chosen payment first, and then the newest. */
    @Test
    void fromSeveralPayments() {
        JsonNode o = booked();
        JsonNode first = paid(o, "UPI", "50000");
        JsonNode second = overpaid(o, "UPI", "80000");
        JsonNode third = overpaid(o, "UPI", "18862");
        assertThat(due(o)).isEqualTo("-30000.00");
        Response tooHigh = refund(first, "30000.01", "CASH");
        refused(tooHigh, 422, "REFUND_TOO_HIGH");
        assertThat(text(tooHigh.json(), "params", "most")).isEqualTo("30000.00");
        JsonNode r = refund(third, "30000", "CASH").json();
        assertThat(each(r.path("payments"), "amount")).containsExactly("18862.00", "11138.00");
        assertThat(each(r.path("payments"), "originalId")).containsExactly(idOf(third), idOf(second));
        assertThat(each(r.path("payments"), "number")).allMatch(n -> n.startsWith("RFD/")).doesNotHaveDuplicates();
        assertThat(text(r, "balance", "due")).isEqualTo("0.00");
        // Of the third nothing is left, so another refund that starts there comes from the second.
        overpaid(o, "UPI", "1");
        JsonNode again = refund(third, "1", "CASH").json();
        assertThat(each(again.path("payments"), "originalId")).doesNotContain(idOf(third)).hasSize(1);
    }

    @Test
    void moneyForOldGold() {
        JsonNode o = booked();
        JsonNode g = gold(o, staff.token(), "grossWeight", "20.200").json(); // 192000
        refused(refund(g, "100", "OLD_GOLD"), 400, "FIELD_INVALID");
        JsonNode r = refund(g, "73138", "CASH").json();
        assertThat(text(r, "balance", "due")).isEqualTo("0.00");
    }

    @Test
    void refusedRefunds() {
        JsonNode o = booked();
        JsonNode p = overpaid(o, "UPI", "130000");
        String path = PAYMENTS + "/" + idOf(p) + "/refund";
        refused(saveNew(path, staff.token(), fields("amount", "1", "method", "UPI", "reason", "No")), 403, "NOT_ALLOWED");
        refused(saveNew(path, shop.owner(), fields("amount", "1", "method", "UPI")), 422, "REASON_NEEDED");
        refused(refund(p, "0", "UPI"), 400, "FIELD_INVALID");
        UUID key = UUID.randomUUID();
        var body = fields("amount", "138", "method", "UPI", "reason", "Too much");
        Response first = save(path, shop.owner(), key, body);
        done(first, 201);
        assertThat(save(path, shop.owner(), key, body).json()).isEqualTo(first.json());
        assertThat(count("payment")).isEqualTo(2);
        refused(refund(first.json(), "1", "UPI"), 409, "STEP_NOT_ALLOWED");

        JsonNode small = overpaid(o, "UPI", "1");
        JsonNode reversal = reverse(small).json();
        refused(refund(small, "1", "UPI"), 409, "STEP_NOT_ALLOWED");
        refused(refund(reversal, "1", "UPI"), 409, "STEP_NOT_ALLOWED");
    }
}
