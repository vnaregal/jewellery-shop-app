package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The owner decides how much of an advance goes back and how much the shop keeps (FR-ORD-15). */
class CancelWithMoneyTest extends BillingTest {

    private JsonNode order;
    private JsonNode cash;
    private JsonNode bangle;

    /** 20000 in cash, and then old gold for 48000. */
    @BeforeEach
    void anAdvance() {
        order = booked();
        cash = paid(order, "CASH", "20000");
        Response r = gold(order, staff.token());
        done(r, 201);
        bangle = r.json();
    }

    private Response cancel(String token, Object... money) {
        var body = body(read(order).path("version").asInt(), "reason", "Wedding is off");
        body.putAll(fields(money));
        return saveNew(path(order) + "/cancel", token, body);
    }

    private void ends(Response r, String kept) {
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("CANCELLED");
        assertThat(text(r.json(), "retainedAmount")).isEqualTo(kept);
        assertThat(text(r.json(), "balance", "billTotal")).isEqualTo("0.00");
        assertThat(text(r.json(), "balance", "due")).isEqualTo("0.00");
        assertThat(text(r.json(), "balance", "netPayments")).isEqualTo(kept);
    }

    private JsonNode payments() {
        return call("GET", PAYMENTS + "?jobId=" + text(order, "id"), staff.token(), null).json().path("items");
    }

    @Test
    void allGivenBack() {
        ends(cancel(shop.owner(), "refundAmount", "68000", "keepAmount", "0", "refundMethod", "BANK"), "0.00");
        assertThat(count("payment")).isEqualTo(4);
        refused(pay(order, "CASH", "1"), 409, "STEP_NOT_ALLOWED");
    }

    @Test
    void allKept() {
        ends(cancel(shop.owner(), "refundAmount", "0", "keepAmount", "68000"), "68000.00");
        assertThat(count("payment")).isEqualTo(2);
    }

    @Test
    void someOfEach() {
        ends(cancel(shop.owner(), "refundAmount", "60000", "keepAmount", "8000", "refundMethod", "CASH"), "8000.00");
        JsonNode list = payments();
        assertThat(each(list, "amount").subList(0, 2)).containsExactlyInAnyOrder("48000.00", "12000.00");
        for (int i = 0; i < 2; i++) {
            String original = text(list, String.valueOf(i), "amount").equals("48000.00") ? idOf(bangle) : idOf(cash);
            assertThat(text(list, String.valueOf(i), "originalId")).isEqualTo(original); // the newest payment first
        }
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action()).isEqualTo("ORDER_CANCELLED");
        assertThat(text(a.after(), "refunded")).isEqualTo("60000.00");
        assertThat(text(a.after(), "kept")).isEqualTo("8000.00");
    }

    @Test
    void refusedAmounts() {
        for (Object[] bad : new Object[][] {{}, {"refundAmount", "68000"}, {"keepAmount", "68000"},
                {"refundAmount", "60000", "keepAmount", "7999.99", "refundMethod", "CASH"},
                {"refundAmount", "-1", "keepAmount", "68001", "refundMethod", "CASH"},
                {"refundAmount", "68000", "keepAmount", "0"},
                {"refundAmount", "68000", "keepAmount", "0", "refundMethod", "OLD_GOLD"}}) {
            refused(cancel(shop.owner(), bad), 400, "FIELD_INVALID");
        }
        refused(cancel(staff.token(), "refundAmount", "68000", "keepAmount", "0", "refundMethod", "CASH"), 403, "OWNER_ONLY");
        assertThat(text(read(order), "status")).isEqualTo("BOOKED");
        assertThat(count("payment")).isEqualTo(2);
    }

    /** The gold itself goes back, and then only the cash is left to decide about. */
    @Test
    void goldBackAndCashBack() {
        done(reverse(bangle), 201);
        ends(cancel(shop.owner(), "refundAmount", "20000", "keepAmount", "0", "refundMethod", "UPI"), "0.00");
    }

    @Test
    void nothingLeftToDecide() {
        done(reverse(bangle), 201);
        done(reverse(cash), 201);
        ends(cancel(staff.token()), "0.00");
    }

    /** The owner's screen still showed the money. Never a silent yes: they might hand over cash that no entry shows. */
    @Test
    void moneyGoneMeanwhile() {
        done(reverse(bangle), 201);
        done(reverse(cash), 201);
        for (Object[] old : new Object[][] {{"refundAmount", "20000", "keepAmount", "0", "refundMethod", "CASH"},
                {"refundAmount", "0", "keepAmount", "20000"}, {"refundAmount", "20000"}, {"keepAmount", "20000"}}) {
            refused(cancel(shop.owner(), old), 400, "FIELD_INVALID");
        }
        assertThat(text(read(order), "status")).isEqualTo("BOOKED");
        ends(cancel(shop.owner(), "refundAmount", "0", "keepAmount", "0"), "0.00");
    }

    /** A wrong refund can still be put right, but no receipt can be taken away: the customer would seem to owe money. */
    @Test
    void correctedAfterwards() {
        ends(cancel(shop.owner(), "refundAmount", "20000", "keepAmount", "48000", "refundMethod", "CASH"), "48000.00");
        refused(reverse(cash), 409, "STEP_NOT_ALLOWED");
        JsonNode wrong = payments().path(0);
        Response r = saveNew(PAYMENTS + "/" + text(wrong, "id") + "/reverse", shop.owner(), fields("reason", "It was UPI"));
        done(r, 201);
        assertThat(text(r.json(), "balance", "due")).isEqualTo("-20000.00");
        assertThat(text(refund(bangle, "20000", "UPI").json(), "balance", "due")).isEqualTo("0.00");
    }
}
