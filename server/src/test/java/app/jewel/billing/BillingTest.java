package app.jewel.billing;

import app.jewel.orders.OrderTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/** The shop of {@link OrderTest}, with calls for money. */
public abstract class BillingTest extends OrderTest {

    protected static final String PAYMENTS = API + "/payments";
    protected static final String OLD_GOLD = API + "/old-gold";
    protected static final String INVOICES = API + "/invoices";
    protected static final String PAN = "QWXYZ1234K";

    /** A tax invoice needs the address. */
    @BeforeEach
    void whereTheCustomerLives() {
        db.sql("update customer set address = '1 Temple Street' where id = :c").param("c", customer).update();
    }

    /** Asked for by staff, with a new key. */
    protected Response bill(JsonNode order, String total, Object... more) {
        var body = fields("jobId", text(order, "id"), "expectedTotal", total);
        body.putAll(fields(more));
        return saveNew(INVOICES, staff.token(), body);
    }

    protected JsonNode billed(JsonNode order, String total, Object... more) {
        Response r = bill(order, total, more);
        done(r, 201);
        return r.json();
    }

    /** Taken by staff, with a new key. */
    protected Response pay(JsonNode order, String method, String amount, Object... more) {
        var body = fields("jobId", text(order, "id"), "method", method, "amount", amount);
        body.putAll(fields(more));
        return saveNew(PAYMENTS, staff.token(), body);
    }

    protected JsonNode paid(JsonNode order, String method, String amount, Object... more) {
        Response r = pay(order, method, amount, more);
        done(r, 201);
        return r.json();
    }

    /** The old bangle of the SRS, worth 48000 at 10000. */
    protected Response gold(JsonNode order, String token, Object... more) {
        var body = fields("jobId", text(order, "id"), "caratId", carat("22K").toString(), "description", "Old bangle, worn",
                "grossWeight", "5.200", "deductionWeight", "0.200", "lossPercent", "4");
        body.putAll(fields(more));
        return saveNew(OLD_GOLD, token, body);
    }

    protected JsonNode booked() {
        return book(draft(item()));
    }

    /** The chain of the SRS, booked and finished at 10.900 g: 123534.00. */
    protected JsonNode finished() {
        return finish(booked());
    }

    protected JsonNode finish(JsonNode order) {
        done(change(order, 0, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        done(change(read(order), 0, "/progress", staff.token(), "newStatus", "QUALITY_CHECK"), 200);
        done(change(read(order), 0, "/complete", staff.token(), "grossWeight", "10.900"), 200);
        return read(order);
    }

    /** By the owner, for the payment in this answer. */
    protected Response refund(JsonNode payment, String amount, String method) {
        return saveNew(PAYMENTS + "/" + idOf(payment) + "/refund", shop.owner(),
                fields("amount", amount, "method", method, "reason", "Paid too much"));
    }

    protected Response reverse(JsonNode payment) {
        return saveNew(PAYMENTS + "/" + idOf(payment) + "/reverse", shop.owner(), fields("reason", "Entered twice"));
    }

    /** Of a payment, of old gold, or of the first entry of a refund or reversal. */
    protected static String idOf(JsonNode p) {
        return p.has("payment") ? text(p, "payment", "id") : p.has("paymentId") ? text(p, "paymentId") : text(p, "payments", "0", "id");
    }

    protected Response cancelBill(JsonNode bill) {
        return cancelBill(UUID.fromString(text(bill, "id")));
    }

    /** By the owner. */
    protected Response cancelBill(UUID bill) {
        return saveNew(INVOICES + "/" + bill + "/cancel", shop.owner(), fields("reason", "Wrong weight"));
    }

    /** With the version the order has now. */
    protected Response deliver(JsonNode order, String token, Object... more) {
        var body = body(read(order).path("version").asInt(), "recipient", "Asha, her sister");
        body.putAll(fields(more));
        return saveNew(path(order) + "/deliver", token, body);
    }

    /** Finished, billed, paid by UPI and handed over. */
    protected JsonNode sold() {
        JsonNode order = finished();
        billed(order, "123534.00");
        paid(order, "UPI", "123534");
        done(deliver(order, staff.token()), 200);
        return order;
    }

    protected String due(JsonNode order) {
        return text(read(order), "balance", "due");
    }

    /** What was stored for one payment. */
    protected String column(JsonNode payment, String column) {
        return db.sql("select " + column + "::text from payment where id = :id")
                .param("id", UUID.fromString(text(payment, "payment", "id"))).query(String.class).optional().orElse(null);
    }
}
