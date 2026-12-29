package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** From booking to handover and back again. Every save is sent twice, as after a lost answer (AC-14). */
class WholeSaleTest extends BillingTest {

    private static final List<String> TABLES = List.of("job", "order_item", "price_calculation", "progress_event", "payment",
            "old_gold", "invoice", "invoice_line", "delivery", "audit_log");

    private Map<String, Integer> rows() {
        Map<String, Integer> out = new LinkedHashMap<>();
        TABLES.forEach(t -> out.put(t, count(t)));
        return out;
    }

    private JsonNode twice(String path, String token, int status, Object body) {
        UUID key = UUID.randomUUID();
        Response first = save(path, token, key, body);
        done(first, status);
        Map<String, Integer> rows = rows();
        Response again = save(path, token, key, body);
        done(again, status);
        assertThat(again.json()).as(path).isEqualTo(first.json());
        assertThat(rows()).as(path).isEqualTo(rows);
        refused(save(path, token, key, fields("other", 1)), 409, "KEY_REUSED");
        return first.json();
    }

    /** AC-15: the plan of the shop ended after the booking. */
    @Test
    void afterThePlanEnded() {
        JsonNode o = booked();
        planUntil(today().minusDays(1));
        String job = text(o, "id");
        twice(PAYMENTS, staff.token(), 201, fields("jobId", job, "method", "CASH", "amount", "20000"));
        twice(OLD_GOLD, staff.token(), 201, fields("jobId", job, "caratId", carat("22K").toString(), "description", "Bangle",
                "grossWeight", "5.200", "deductionWeight", "0.200", "lossPercent", "4"));
        finish(o);
        JsonNode bill = twice(INVOICES, staff.token(), 201, fields("jobId", job, "expectedTotal", "123534.00"));
        assertThat(text(bill, "balance", "due")).isEqualTo("55534.00");
        JsonNode last = twice(PAYMENTS, staff.token(), 201, fields("jobId", job, "method", "UPI", "amount", "55534"));
        JsonNode given = twice(path(o) + "/deliver", staff.token(), 200,
                body(read(o).path("version").asInt(), "recipient", "Asha"));
        assertThat(text(given, "status")).isEqualTo("DELIVERED");
        assertThat(text(given, "balance", "due")).isEqualTo("0.00");

        twice(INVOICES + "/" + text(bill, "id") + "/cancel", shop.owner(), 200, fields("reason", "Wrong weight"));
        done(change(read(o), 0, "/complete", shop.owner(), "grossWeight", "10.500"), 200);
        JsonNode second = twice(INVOICES, staff.token(), 201, fields("jobId", job, "expectedTotal", "118862.00"));
        assertThat(text(second, "balance", "due")).isEqualTo("-4672.00");
        JsonNode back = twice(PAYMENTS + "/" + idOf(last) + "/refund", shop.owner(), 201,
                fields("amount", "4672", "method", "UPI", "reason", "Wrong weight"));
        assertThat(text(back, "balance", "due")).isEqualTo("0.00");
        twice(PAYMENTS + "/" + idOf(back) + "/reverse", shop.owner(), 201, fields("reason", "It was cash"));
        assertThat(due(o)).isEqualTo("-4672.00");
    }

    @Test
    void cancelledTwice() {
        JsonNode o = booked();
        paid(o, "CASH", "20000");
        JsonNode r = twice(path(o) + "/cancel", shop.owner(), 200, body(read(o).path("version").asInt(), "reason", "No",
                "refundAmount", "15000", "keepAmount", "5000", "refundMethod", "CASH"));
        assertThat(text(r, "retainedAmount")).isEqualTo("5000.00");
    }
}
