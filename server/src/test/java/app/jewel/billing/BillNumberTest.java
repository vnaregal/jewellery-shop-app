package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.testsupport.TestDb;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BillNumberTest extends BillingTest {

    /**
     * AC-12: no repeat, and a bill that fails leaves no gap. On a slow computer some wait too long: they are sent again, as
     * the app does.
     * Three bills go before, because the first ones after a start are slow.
     */
    @Test
    void fortyAtTheSameMoment() {
        for (int i = 0; i < 3; i++) {
            billed(finished(), "123534.00");
        }
        List<JsonNode> orders = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            JsonNode o = booked();
            ready(o, 0);
            orders.add(o);
        }
        later(Duration.ofMinutes(1)); // a new minute for the request limit
        AtomicInteger next = new AtomicInteger();
        List<Response> answers = atOnce(40, () -> {
            int i = next.getAndIncrement();
            return saveNewWhenBusyAgain(INVOICES, staff.token(),
                    fields("jobId", text(orders.get(i), "id"), "expectedTotal", i % 4 == 0 ? "1.00" : "118862.00"));
        });
        assertThat(answers.stream().filter(r -> r.status() != 201)).hasSize(10).allMatch(r -> r.code().equals("TOTAL_CHANGED"));
        String year = Numbering.financialYear(today());
        assertThat(answers.stream().filter(r -> r.status() == 201).map(r -> text(r.json(), "number")))
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(4, 33).mapToObj(n -> "INV/%s/%04d".formatted(year, n)).toList());
    }

    /** The bills before it are slow, so this one gives up. Nothing of it is kept, so the same request can be sent again. */
    @Test
    void waitedTooLong() {
        var body = fields("jobId", text(finished(), "id"), "expectedTotal", "123534.00");
        UUID key = UUID.randomUUID();
        String year = Numbering.financialYear(today());
        Response busy = new PlainTx(TestDb.get().app()).run(c -> {
            c.sql("select pg_advisory_xact_lock(hashtext(:shop), hashtext(:series))").param("shop", shop.id().toString())
                    .param("series", "INVOICE " + year).query().singleRow();
            return save(INVOICES, staff.token(), key, body);
        });
        refused(busy, 503, "BUSY");
        assertThat(count("invoice")).isZero();
        Response again = save(INVOICES, staff.token(), key, body);
        done(again, 201);
        assertThat(text(again.json(), "number")).isEqualTo("INV/" + year + "/0001");
    }

    /** The year ends at midnight in India, not at midnight UTC. */
    @Test
    void newYear() {
        JsonNode last = finished();
        JsonNode first = finished();
        LocalDate march = LocalDate.of(today().plusMonths(9).getYear(), 3, 31);
        later(Duration.between(clock.instant(), march.atTime(23, 59).atZone(INDIA).toInstant()));
        assertThat(text(billed(last, "123534.00"), "number")).isEqualTo("INV/" + Numbering.financialYear(march) + "/0001");
        later(Duration.ofMinutes(2));
        JsonNode b = billed(first, "123534.00");
        assertThat(text(b, "invoiceDate")).isEqualTo(march.plusDays(1).toString());
        assertThat(text(b, "number")).isEqualTo("INV/" + Numbering.financialYear(march.plusDays(1)) + "/0001");
        assertThat(Numbering.financialYear(march)).isNotEqualTo(Numbering.financialYear(march.plusDays(1)));
    }
}
