package app.jewel.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class OldGoldTest extends BillingTest {

    /** The numbers of SRS 5.2 (AC-08). */
    @Test
    void srsExample() {
        JsonNode o = booked();
        paid(o, "CASH", "20000");
        Response r = gold(o, staff.token());
        done(r, 201);
        JsonNode g = r.json();
        assertThat(text(g, "number")).endsWith("/0002");
        assertThat(text(g, "netWeight")).isEqualTo("5.000");
        assertThat(text(g, "payableWeight")).isEqualTo("4.800");
        assertThat(text(g, "dayRate")).isEqualTo("10000.00");
        assertThat(text(g, "rate")).isEqualTo("10000.00");
        assertThat(text(g, "value")).isEqualTo("48000.00");
        assertThat(text(g, "balance", "due")).isEqualTo("50862.00");
        assertThat(text(read(o), "balance", "billTotal")).isEqualTo("118862.00");
        nextMorning();
        rate("22K", "12000");
        assertThat(due(o)).isEqualTo("50862.00");
        assertThat(text(listed("").getFirst(), "value")).isEqualTo("48000.00");
    }

    /** AC-29 */
    @Test
    void rates() {
        JsonNode o = booked();
        for (String rate : List.of("9900", "10000")) {
            refused(gold(o, staff.token(), "rate", rate, "rateReason", "Good customer"), 403, "OWNER_ONLY");
        }
        refused(gold(o, shop.owner(), "rate", "9500"), 422, "REASON_NEEDED");
        Response unusual = gold(o, shop.owner(), "rate", "8000", "rateReason", "Poor quality");
        refused(unusual, 422, "RATE_UNUSUAL");
        assertThat(text(unusual.json(), "params", "lastRate")).isEqualTo("10000.00");
        done(gold(o, shop.owner(), "rate", "8000", "rateReason", "Poor quality", "confirmBigChange", true), 201);
        Response r = gold(o, shop.owner(), "rate", "9500", "rateReason", "Poor quality");
        done(r, 201);
        assertThat(text(r.json(), "dayRate")).isEqualTo("10000.00");
        assertThat(text(r.json(), "rate")).isEqualTo("9500.00");
        assertThat(text(r.json(), "value")).isEqualTo("45600.00");
        assertThat(db.sql("select rate_changed_by from old_gold where payment_id = :p")
                .param("p", UUID.fromString(text(r.json(), "paymentId"))).query(UUID.class).single()).isEqualTo(shop.ownerId());
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action()).isEqualTo("OLD_GOLD_TAKEN");
        assertThat(a.reason()).isEqualTo("Poor quality");
        assertThat(text(a.after(), "dayRate")).isEqualTo("10000.00");
        assertThat(text(a.after(), "rate")).isEqualTo("9500.00");
        nextMorning();
        refused(gold(o, staff.token()), 409, "RATE_MISSING");
        refused(gold(o, shop.owner(), "rate", "9500", "rateReason", "Poor quality"), 409, "RATE_MISSING");
    }

    @Test
    void refusedValues() {
        JsonNode o = booked();
        for (Object[] bad : new Object[][] {{"deductionWeight", "5.200"}, {"deductionWeight", "6"}, {"lossPercent", "100"},
                {"grossWeight", "0.200"}}) {
            refused(gold(o, staff.token(), bad), 400, "WEIGHT_INVALID");
        }
        for (Object[] bad : new Object[][] {{"lossPercent", "101"}, {"grossWeight", "-1"}, {"description", ""},
                {"grossWeight", "999999999.999"}, {"grossWeight", null}}) {
            refused(gold(o, staff.token(), bad), 400, "FIELD_INVALID");
        }
        db.sql("update carat set active = false where id = :c").param("c", carat("22K")).update();
        refused(gold(o, staff.token()), 400, "FIELD_INVALID");
        db.sql("update carat set active = true where id = :c").param("c", carat("22K")).update();
        refused(gold(draft(item()), staff.token()), 409, "STEP_NOT_ALLOWED");
        assertThat(count("payment")).isZero();
    }

    /** It is not cash either, so no limit counts it. */
    @Test
    void worthMoreThanTheOrder() {
        JsonNode o = booked();
        Response r = gold(o, staff.token(), "grossWeight", "50.200");
        done(r, 201);
        assertThat(text(r.json(), "value")).isEqualTo("480000.00");
        assertThat(text(r.json(), "balance", "due")).isEqualTo("-361138.00");
        paid(booked(), "CASH", "1000");
    }

    private List<JsonNode> listed(String query) {
        Response r = call("GET", OLD_GOLD + "?" + query, staff.token(), null);
        done(r, 200);
        return new ArrayList<>(r.json().path("items").values());
    }

    @Test
    void list() {
        JsonNode o = booked();
        rate("18K", "8000");
        paid(o, "UPI", "1");
        done(gold(o, staff.token()), 201);
        done(gold(o, staff.token(), "caratId", carat("18K").toString(), "description", "Earrings"), 201);
        java.time.LocalDate day = today();
        nextMorning();
        rate("22K", "10000");
        done(gold(o, staff.token(), "description", "Coin"), 201);
        assertThat(listed("")).extracting(g -> text(g, "description")).containsExactly("Coin", "Earrings", "Old bangle, worn");
        assertThat(listed("to=" + day)).hasSize(2);
        assertThat(listed("from=" + today())).hasSize(1);
        assertThat(listed("caratId=" + carat("18K"))).singleElement().satisfies(g -> {
            assertThat(text(g, "carat")).isEqualTo("18K");
            assertThat(text(g, "jobNumber")).isEqualTo("ORD-1001");
            assertThat(text(g, "customerName")).isNotBlank();
            assertThat(g.path("givenBack").asBoolean(true)).isFalse();
        });
        JsonNode page = call("GET", OLD_GOLD + "?limit=2", staff.token(), null).json();
        assertThat(listed("limit=2&cursor=" + text(page, "nextCursor"))).extracting(g -> text(g, "description"))
                .containsExactly("Old bangle, worn");
    }
}
