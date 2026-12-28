package app.jewel.rates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class RateTest extends HttpTest {

    private static final String RATES = "/api/v1/rates";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @Autowired
    Rates rates;
    @Autowired
    TenantTx tenantTx;

    private Shop shop;
    private UUID carat;

    @BeforeEach
    void aShop() {
        shop = newShop();
        carat = caratOf(shop, "22K");
    }

    private UUID caratOf(Shop s, String code) {
        return db.sql("select id from carat where tenant_id = :t and code = :c").param("t", s.id()).param("c", code)
                .query(UUID.class).single();
    }

    private String owner() {
        return tokenOf(shop.ownerId());
    }

    private Response enter(String token, UUID caratId, String rate, Object... more) {
        var body = fields("caratId", caratId, "rate", rate);
        body.putAll(fields(more));
        return call("POST", RATES, token, body);
    }

    private void entered(String rate, Object... more) {
        Response r = enter(owner(), carat, rate, more);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
    }

    private JsonNode current(String code) {
        for (JsonNode line : call("GET", RATES + "/current", owner(), null).json().path("items")) {
            if (line.path("code").asString("").equals(code)) {
                return line;
            }
        }
        return null;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), INDIA);
    }

    /** Moves the clock on to this time in India, today or tomorrow. */
    private void goTo(LocalTime time) {
        Duration wait = Duration.between(LocalTime.ofInstant(clock.instant(), INDIA), time);
        clock.advance(wait.isNegative() ? wait.plusDays(1) : wait);
    }

    @Test
    void enterAndRead() {
        assertThat(current("22K").toString()).contains("\"entered\":false").doesNotContain("enteredAt");
        Response r = enter(shop.owner(), carat, "10300");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        assertThat(r.json().path("rate").asString("")).isEqualTo("10300.00");
        assertThat(r.json().path("businessDate").asString("")).isEqualTo(today().toString());
        assertThat(r.json().path("enteredBy").asString("")).isEqualTo(shop.ownerId().toString());
        assertThat(current("22K").path("entered").asBoolean()).isTrue();
        assertThat(current("22K").path("rate").asString("")).isEqualTo("10300.00");
        assertThat(current("24K").path("entered").asBoolean()).isFalse();
    }

    @Test
    void secondEntryWins() {
        entered("10000");
        entered("10100");
        assertThat(current("22K").path("rate").asString("")).isEqualTo("10100.00");
        assertThat(history("").findValuesAsString("rate")).containsExactly("10100.00", "10000.00");
        assertThat(audit(shop.id())).last().satisfies(a -> {
            assertThat(a.action()).isEqualTo("RATE_ENTERED");
            assertThat(a.before().path("rate").asString("")).isEqualTo("10000.00");
            assertThat(a.after().path("rate").asString("")).isEqualTo("10100.00");
        });
    }

    private JsonNode history(String query) {
        Response r = call("GET", RATES + query, owner(), null);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json().path("items");
    }

    @Test
    void yesterdaysRateIsNeverUsed() {
        goTo(LocalTime.of(23, 59));
        entered("10000");
        TodayRate now = tenantTx.run(shop.id(), tx -> rates.today(tx, shop.id(), carat));
        assertThat(now.rate()).isEqualByComparingTo("10000");
        LocalDate tomorrow = today().plusDays(1);
        goTo(LocalTime.MIDNIGHT);
        assertThat(today()).isEqualTo(tomorrow);
        assertThat(current("22K").path("entered").asBoolean()).isFalse();
        assertThatThrownBy(() -> tenantTx.run(shop.id(), tx -> rates.today(tx, shop.id(), carat)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(409);
                    assertThat(e.code()).isEqualTo("RATE_MISSING");
                    assertThat(e.params()).containsEntry("carats", List.of("22K")).containsEntry("date", tomorrow);
                });
    }

    @Test
    void bigChange() {
        entered("10000");
        for (String unusual : List.of("11000.01", "8999.99", "1030", "103000")) {
            Response r = enter(owner(), carat, unusual);
            refused(r, 422, "RATE_UNUSUAL");
            assertThat(r.json().path("params").path("lastRate").asString("")).isEqualTo("10000.00");
            refused(enter(owner(), carat, unusual, "confirmBigChange", false), 422, "RATE_UNUSUAL");
        }
        entered("11000");
        entered("9900");
        clock.advance(Duration.ofDays(7));
        refused(enter(owner(), carat, "12000"), 422, "RATE_UNUSUAL");
        entered("12000", "confirmBigChange", true);
        assertThat(enter(owner(), caratOf(shop, "18K"), "1").status()).as("first entry").isEqualTo(201);
    }

    @Test
    void tenPercentDownIsUsual() {
        entered("10000");
        entered("9000");
    }

    @Test
    void staffNeedPermission() {
        Member staff = addMember(shop.id(), "STAFF");
        refused(enter(staff.token(), carat, "10000"), 403, "NOT_ALLOWED");
        assertThat(call("GET", RATES + "/current", staff.token(), null).status()).isEqualTo(200);
        assertThat(call("GET", RATES, staff.token(), null).status()).isEqualTo(200);
        call("PATCH", "/api/v1/settings", shop.owner(), body(0, "staffCanEnterRates", true));
        assertThat(enter(staff.token(), carat, "10000").status()).isEqualTo(201);
        String goldsmith = addMember(shop.id(), "GOLDSMITH").token();
        refused(call("GET", RATES + "/current", goldsmith, null), 403, "NOT_ALLOWED");
        refused(enter(goldsmith, carat, "10000"), 403, "NOT_ALLOWED");
    }

    @Test
    void refusedValues() {
        for (String bad : List.of("0", "0.00", "10,300", "-5", "10300.555")) {
            refused(enter(shop.owner(), carat, bad), 400, "FIELD_INVALID");
        }
        refused(enter(shop.owner(), UUID.randomUUID(), "1"), 404, "NOT_FOUND");
        refused(enter(shop.owner(), caratOf(newShop(), "22K"), "1"), 404, "NOT_FOUND");
        refused(call("GET", RATES + "?from=yesterday", shop.owner(), null), 400, "FIELD_INVALID");
    }

    @Test
    void switchedOffCarat() {
        entered("10000");
        db.sql("update carat set active = false where id = :c").param("c", carat).update();
        Response r = enter(shop.owner(), carat, "10000");
        refused(r, 400, "FIELD_INVALID");
        assertThat(r.json().path("fields").has("caratId")).isTrue();
        assertThat(current("22K")).isNull();
        assertThat(history("")).hasSize(1);
    }

    @Test
    void history() {
        List<LocalDate> days = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            days.add(today());
            entered(String.valueOf(10000 + i));
            clock.advance(Duration.ofDays(1));
        }
        assertThat(enter(owner(), caratOf(shop, "18K"), "8000").status()).isEqualTo(201);
        assertThat(history("?carat=" + carat)).hasSize(4);
        assertThat(history("?carat=" + carat + "&from=" + days.get(1) + "&to=" + days.get(2)).findValuesAsString("rate"))
                .containsExactly("10002.00", "10001.00");
        Set<String> seen = new HashSet<>();
        String cursor = "";
        for (int size : new int[] {2, 2, 1}) {
            JsonNode page = call("GET", RATES + "?limit=2" + cursor, owner(), null).json();
            assertThat(page.path("items")).hasSize(size);
            page.path("items").forEach(r -> assertThat(seen.add(r.path("id").asString(""))).isTrue());
            cursor = "&cursor=" + page.path("nextCursor").asString("");
        }
    }
}
