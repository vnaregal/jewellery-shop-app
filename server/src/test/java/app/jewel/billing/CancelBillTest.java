package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CancelBillTest extends BillingTest {

    private Response cancel(JsonNode bill) {
        return saveNew(INVOICES + "/" + text(bill, "id") + "/cancel", shop.owner(), fields("reason", "Wrong weight"));
    }

    /** AC-11 */
    @Test
    void billedAgain() {
        JsonNode o = finished();
        paid(o, "CASH", "20000");
        JsonNode first = billed(o, "123534.00");
        String path = INVOICES + "/" + text(first, "id") + "/cancel";
        refused(saveNew(path, staff.token(), fields("reason", "Wrong weight")), 403, "NOT_ALLOWED");
        refused(saveNew(path, shop.owner(), fields()), 422, "REASON_NEEDED");
        Response r = cancel(first);
        done(r, 200);
        assertThat(text(r.json(), "status")).isEqualTo("CANCELLED");
        assertThat(text(r.json(), "number")).isEqualTo(text(first, "number"));
        assertThat(text(r.json(), "cancelReason")).isEqualTo("Wrong weight");
        assertThat(text(r.json(), "cancelledBy")).isNotBlank();
        assertThat(r.json().path("balance").path("estimated").asBoolean()).isTrue();
        assertThat(audit(shop.id()).getLast()).satisfies(a -> {
            assertThat(a.action()).isEqualTo("BILL_CANCELLED");
            assertThat(a.reason()).isEqualTo("Wrong weight");
        });
        refused(cancel(first), 409, "STEP_NOT_ALLOWED");

        JsonNode now = read(o);
        assertThat(text(now, "status")).isEqualTo("READY");
        assertThat(now.path("bill").isNull()).isTrue();
        done(change(now, 0, "/complete", staff.token(), "grossWeight", "10.500"), 200);
        JsonNode second = billed(o, "118862.00");
        assertThat(text(second, "number")).endsWith("/0002");
        assertThat(text(second, "replacesId")).isEqualTo(text(first, "id"));
        assertThat(text(second, "balance", "due")).isEqualTo("98862.00");
        assertThat(each(call("GET", INVOICES, staff.token(), null).json().path("items"), "status"))
                .containsExactly("ISSUED", "CANCELLED");
    }

    private void at(LocalDate day, int hour, int minute) {
        later(Duration.between(clock.instant(), day.atTime(hour, minute).atZone(INDIA).toInstant()));
    }

    @Test
    void untilTheLastDay() {
        settings("invoice_cancel_days = 1");
        JsonNode one = billed(finished(), "123534.00");
        JsonNode two = billed(finished(), "123534.00");
        LocalDate day = LocalDate.parse(text(one, "invoiceDate"));
        at(day.plusDays(1), 23, 59);
        done(cancel(one), 200);
        at(day.plusDays(2), 0, 1);
        Response late = cancel(two);
        refused(late, 409, "CANCEL_TIME_OVER");
        assertThat(text(late.json(), "params", "date")).isEqualTo(day.plusDays(1).toString());
    }

    @Test
    void onlyTheSameDay() {
        settings("invoice_cancel_days = 0");
        JsonNode one = billed(finished(), "123534.00");
        JsonNode two = billed(finished(), "123534.00");
        done(cancel(one), 200);
        at(LocalDate.parse(text(two, "invoiceDate")).plusDays(1), 0, 1);
        refused(cancel(two), 409, "CANCEL_TIME_OVER");
    }
}
