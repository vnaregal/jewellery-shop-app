package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class TaxRuleTest extends HttpTest {

    private static final String RULES = "/api/v1/settings/tax-rules";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final String[][] PARTS = {{"JEWELLERY", "METAL"}, {"JEWELLERY", "MAKING"}, {"JEWELLERY", "STONE"},
            {"JEWELLERY", "HALLMARK"}, {"JEWELLERY", "OTHER"}, {"REPAIR", "LABOUR"}, {"REPAIR", "METAL"},
            {"REPAIR", "PARTS"}, {"REPAIR", "OTHER"}};

    private Shop shop;

    @BeforeEach
    void aShop() {
        shop = newShop();
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), INDIA);
    }

    private Response add(String workType, String component, String rate, LocalDate from) {
        return call("POST", RULES, shop.owner(),
                fields("workType", workType, "component", component, "gstRate", rate, "effectiveFrom", from.toString()));
    }

    private void added(String workType, String component, String rate, LocalDate from) {
        Response r = add(workType, component, rate, from);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
    }

    /** The percent in force for the metal of jewellery, or null. */
    private String metalRate(String token) {
        String found = null;
        JsonNode items = call("GET", RULES, token, null).json().path("items");
        for (JsonNode rule : items) {
            if (rule.path("inForce").asBoolean() && rule.path("workType").asString("").equals("JEWELLERY")
                    && rule.path("component").asString("").equals("METAL")) {
                assertThat(found).as("only one in force").isNull();
                found = rule.path("gstRate").asString("");
            }
        }
        return found;
    }

    @Test
    void startDate() {
        // 20:00 UTC is already the next day in India.
        clock.advance(Duration.between(clock.instant().atOffset(ZoneOffset.UTC).toLocalTime(), LocalTime.of(20, 0))
                .plusDays(1));
        shop = newShop();
        LocalDate utcDay = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        assertThat(today()).isEqualTo(utcDay.plusDays(1));
        refused(add("JEWELLERY", "METAL", "3", utcDay), 400, "DATE_IN_PAST");
        added("JEWELLERY", "METAL", "3", today());
        added("JEWELLERY", "METAL", "5", today().plusDays(1));
    }

    @Test
    void latestStartedWins() {
        added("JEWELLERY", "METAL", "5", today().plusDays(1));
        added("JEWELLERY", "METAL", "3", today());
        assertThat(metalRate(shop.owner())).isEqualTo("3.00");
        clock.advance(Duration.ofDays(1));
        assertThat(metalRate(tokenOf(shop.ownerId()))).isEqualTo("5.00");
    }

    @Test
    void sameDateLastAddedWins() {
        added("JEWELLERY", "METAL", "30", today());
        added("JEWELLERY", "METAL", "3", today());
        assertThat(metalRate(shop.owner())).isEqualTo("3.00");
    }

    @Test
    void refusedValues() {
        refused(add("JEWELLERY", "LABOUR", "3", today()), 400, "FIELD_INVALID");
        refused(add("REPAIR", "MAKING", "3", today()), 400, "FIELD_INVALID");
        for (String rate : List.of("100.01", "-1", "3.005", "3%")) {
            refused(add("JEWELLERY", "METAL", rate, today()), 400, "FIELD_INVALID");
        }
        added("JEWELLERY", "METAL", "100", today());
    }

    @Test
    void setupComplete() {
        db.sql("update shop_settings set gstin = '29AABCT1332L1ZA' where tenant_id = :t").param("t", shop.id()).update();
        for (int i = 0; i < PARTS.length; i++) {
            assertThat(missing()).as("after " + i).contains("GST_RATES");
            boolean last = i == PARTS.length - 1;
            added(PARTS[i][0], PARTS[i][1], "3", last ? today().plusDays(1) : today());
        }
        assertThat(missing()).as("one starts tomorrow").contains("GST_RATES");
        added("REPAIR", "OTHER", "0", today());
        assertThat(missing()).doesNotContain("GST_RATES");
    }

    private String missing() {
        return call("GET", "/api/v1/settings", shop.owner(), null).json().path("setupMissing").toString();
    }

    @Test
    void auditedAndOnlyForTheOwner() {
        added("REPAIR", "LABOUR", "5", today());
        assertThat(audit(shop.id())).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("TAX_RULE_ADDED");
            assertThat(a.after().path("gstRate").asString("")).isEqualTo("5.00");
        });
        String staff = addMember(shop.id(), "STAFF").token();
        refused(call("GET", RULES, staff, null), 403, "NOT_ALLOWED");
        refused(call("POST", RULES, staff, fields()), 403, "NOT_ALLOWED");
    }
}
