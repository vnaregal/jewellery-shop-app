package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.LogCapture;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Nothing that names a person or that somebody typed is logged, also when a call is refused. */
class BillingPrivacyTest extends BillingTest {

    @Test
    void nothingPersonal() {
        settings("cash_limit = 90000000, pan_limit = 1000");
        db.sql("update customer set name = 'Zebuname', address = 'Zebustreet', mobile = '+919812345670' where id = :c")
                .param("c", customer).update();
        try (LogCapture log = new LogCapture()) {
            JsonNode o = booked();
            refused(pay(o, "CASH", "20000", "reference", "Zebureference"), 422, "PAN_NEEDED");
            JsonNode p = paid(o, "CASH", "20000", "reference", "Zebureference", "payerPan", PAN);
            refused(pay(o, "CASH", "x", "payerPan", PAN + "Zebu"), 400, "FIELD_INVALID");
            done(gold(o, shop.owner(), "description", "Zebubangle", "rate", "9900", "rateReason", "Zebureason"), 201);
            finish(o);
            refused(bill(o, "1", "customerPan", PAN), 409, "TOTAL_CHANGED");
            JsonNode b = billed(o, "123534.00", "customerPan", PAN);
            refused(deliver(o, staff.token(), "recipient", "Zeburecipient"), 409, "BALANCE_DUE");
            done(deliver(o, shop.owner(), "recipient", "Zeburecipient", "approvedCredit", due(o)), 200);
            String cancel = INVOICES + "/" + text(b, "id") + "/cancel";
            done(saveNew(cancel, shop.owner(), fields("reason", "Zebureason")), 200);
            refused(saveNew(cancel, shop.owner(), fields("reason", "Zebureason")), 409, "STEP_NOT_ALLOWED");
            String payment = PAYMENTS + "/" + idOf(p);
            refused(saveNew(payment + "/refund", shop.owner(), fields("amount", "1", "method", "UPI", "reason", "Zebureason")),
                    422, "REFUND_TOO_HIGH");
            done(saveNew(payment + "/reverse", shop.owner(), fields("reason", "Zebureason")), 201);
            done(call("GET", PAYMENTS, staff.token(), null), 200);
            done(call("GET", OLD_GOLD, staff.token(), null), 200);
            done(call("GET", INVOICES, staff.token(), null), 200);
            call("GET", "/test/fail", null, null); // proves that the capture works

            assertThat(log.lines()).anyMatch(l -> l.contains("secret"));
            assertThat(log.lines()).noneMatch(l -> l.contains("Zebu") || l.contains(PAN) || l.contains("9812345670"));
        }
        assertThat(audit(shop.id())).noneMatch(a -> {
            String values = a.before().toString() + a.after();
            return values.contains("Zebu") || values.contains(PAN);
        });
    }
}
