package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.billing.Numbering;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SearchTest extends DirectoryTest {

    private JsonNode asha;

    @BeforeEach
    void aCustomer() {
        settings("bill_prefix = 'INV'");
        asha = customer("Asha", null, "address", "Gokul Road");
    }

    private Response ask(String text) {
        return call("GET", API + "/search?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8), staff.token(), null);
    }

    private JsonNode search(String text) {
        Response r = ask(text);
        done(r, 200);
        return r.json();
    }

    /** The documents found, such as "BILL INV/26-27/0012". */
    private List<String> found(String text) {
        return search(text).path("jobs").values().stream()
                .map(j -> text(j, "foundBy", "kind") + " " + text(j, "foundBy", "number")
                        + (j.path("foundBy").path("cancelled").asBoolean(false) ? " cancelled" : "")).toList();
    }

    /** The clock moves on with every test, so the financial year does too. */
    private String year() {
        return Numbering.financialYear(today());
    }

    /** The next document of this kind gets this number. */
    private void next(String type, String period, int number) {
        db.sql("insert into number_series (tenant_id, doc_type, period, last_no) values (:t, :type, :p, :n) "
                + "on conflict (tenant_id, doc_type, period) do update set last_no = :n").param("t", shop.id()).param("type", type)
                .param("p", period).param("n", number - 1).update();
    }

    @Test
    void orders() {
        JsonNode order = book(orderFor(asha));
        book(orderFor(asha));
        for (String typed : List.of("1001", "ORD-1001", "ord 1001", "ORD1001", " 01001 ")) {
            JsonNode answer = search(typed);
            assertThat(answer.path("customers")).isEmpty();
            assertThat(answer.path("jobs")).as(typed).hasSize(1);
            JsonNode found = answer.path("jobs").path(0);
            assertThat(text(found, "id")).isEqualTo(text(order, "id"));
            assertThat(text(found, "type")).isEqualTo("ORDER");
            assertThat(text(found, "number")).isEqualTo("ORD-1001");
            assertThat(text(found, "status")).isEqualTo("BOOKED");
            assertThat(text(found, "customerId")).isEqualTo(text(asha, "id"));
            assertThat(text(found, "customerName")).isEqualTo("Asha");
            assertThat(found(typed)).containsExactly("ORDER ORD-1001");
        }
        for (String typed : List.of("100", "001", "11001", "INV-1001", "26-27/1001", "REP-1001")) {
            assertThat(found(typed)).as(typed).isEmpty();
        }
    }

    @Test
    void billsReceiptsAndRefunds() {
        String year = year();
        next("INVOICE", year, 12);
        next("RECEIPT", year, 12);
        next("REFUND", year, 12);
        JsonNode order = finish(book(orderFor(asha)));
        JsonNode payment = paid(order, "UPI", "130000", "acknowledge", List.of("MORE_THAN_DUE"));
        billed(order, "123534.00");
        done(refund(payment, "6466", "UPI"), 201);
        next("RECEIPT", year, 112);
        paid(book(orderFor(asha)), "UPI", "100");

        List<String> all = List.of("BILL INV/" + year + "/0012", "REFUND RFD/" + year + "/0012", "RECEIPT RCP/" + year + "/0012");
        for (String typed : List.of("12", "0012", year + "/12", year + "/0012")) {
            assertThat(found(typed)).as(typed).isEqualTo(all);
        }
        assertThat(each(search("12").path("jobs"), "id")).containsOnly(text(order, "id")).hasSize(3);
        for (String typed : List.of("INV/" + year + "/0012", "inv 12", "inv/" + year + "/12")) {
            assertThat(found(typed)).as(typed).containsExactly("BILL INV/" + year + "/0012");
        }
        assertThat(found("rcp-12")).containsExactly("RECEIPT RCP/" + year + "/0012");
        assertThat(found("RFD/" + year + "/12")).containsExactly("REFUND RFD/" + year + "/0012");
        assertThat(found("112")).containsExactly("RECEIPT RCP/" + year + "/0112");
        assertThat(found("25-26/12")).isEmpty();
    }

    /** Numbers start again each year, and the prefix is the one on the bill. */
    @Test
    void twoYearsAndAnotherPrefix() {
        String before = year();
        billed(finish(book(orderFor(asha))), "123534.00");
        LocalDate april = LocalDate.of(today().getYear() + (today().getMonthValue() > 3 ? 1 : 0), 4, 1);
        later(Duration.ofDays(ChronoUnit.DAYS.between(today(), april)));
        String year = year();
        assertThat(year).isNotEqualTo(before);
        rate("22K", "10000");
        settings("bill_prefix = 'SLJ'");
        billed(finish(book(orderFor(asha))), "123534.00");
        assertThat(found("1")).containsExactly("BILL SLJ/" + year + "/0001", "BILL INV/" + before + "/0001");
        assertThat(found("INV/" + before + "/1")).containsExactly("BILL INV/" + before + "/0001");
        assertThat(found("SLJ-1")).containsExactly("BILL SLJ/" + year + "/0001");
        assertThat(found(year + "/1")).containsExactly("BILL SLJ/" + year + "/0001");
    }

    @Test
    void cancelled() {
        String year = year();
        JsonNode order = finish(book(orderFor(asha)));
        done(cancelBill(billed(order, "123534.00")), 200);
        done(reverse(paid(order, "UPI", "100")), 201);
        assertThat(found("1")).containsExactly("BILL INV/" + year + "/0001 cancelled", "REFUND RFD/" + year + "/0001",
                "RECEIPT RCP/" + year + "/0001 cancelled");
    }

    /** The order itself comes first. */
    @Test
    void sameDigits() {
        String year = year();
        next("INVOICE", year, 1001);
        next("RECEIPT", year, 12345);
        JsonNode order = finish(book(orderFor(asha)));
        billed(order, "123534.00");
        paid(order, "UPI", "100");
        assertThat(found("1001")).containsExactly("ORDER ORD-1001", "BILL INV/" + year + "/1001");
        assertThat(found("12345")).containsExactly("RECEIPT RCP/" + year + "/12345");
    }

    /** A counter that shares its number with a mobile number finds both. */
    @Test
    void mixed() {
        String year = year();
        JsonNode kavitha = customer("Kavitha ಕವಿತಾ", "9812345670");
        next("RECEIPT", year, 9812);
        paid(book(orderFor(asha)), "UPI", "100");
        JsonNode both = search("9812");
        assertThat(each(both.path("customers"), "id")).containsExactly(text(kavitha, "id"));
        assertThat(text(both, "customers", "0", "mobile")).isEqualTo("+919812345670");
        assertThat(found("9812")).containsExactly("RECEIPT RCP/" + year + "/9812");
        assertThat(each(search("+91 98123 45670").path("customers"), "id")).containsExactly(text(kavitha, "id"));
        assertThat(each(search("ಕವಿ").path("customers"), "id")).containsExactly(text(kavitha, "id"));
        assertThat(each(search("sha").path("customers"), "name")).containsExactly("Asha");
        for (String typed : List.of("%", "_", "/", "\\", "9".repeat(100), "a".repeat(100), "2026")) {
            JsonNode nothing = search(typed);
            assertThat(nothing.path("customers")).as(typed).isEmpty();
            assertThat(nothing.path("jobs")).as(typed).isEmpty();
        }
    }

    @Test
    void nothingTyped() {
        for (Response r : List.of(ask(""), ask("  "), call("GET", API + "/search", staff.token(), null))) {
            done(r, 200);
            assertThat(r.json().path("customers")).isEmpty();
            assertThat(r.json().path("jobs")).isEmpty();
        }
        refused(ask("a".repeat(101)), 400, "FIELD_INVALID");
    }

    @Test
    void closedCustomers() {
        JsonNode duplicate = customer("Asha H", null, "address", "Station Road");
        book(orderFor(duplicate));
        merged(asha, duplicate);
        assertThat(each(search("Asha").path("customers"), "id")).containsExactly(text(asha, "id"));
        assertThat(text(search("1001"), "jobs", "0", "customerName")).isEqualTo("Asha");

        JsonNode person = customer("Usha", null, "address", "Station Road");
        JsonNode sold = finish(book(orderFor(person)));
        billed(sold, "123534.00");
        paid(sold, "UPI", "123534");
        done(deliver(sold, staff.token()), 200);
        done(hide(person(person)), 200);
        assertThat(search("Usha").path("customers")).isEmpty();
        assertThat(search("Hidden").path("customers")).isEmpty();
        assertThat(text(search("1002"), "jobs", "0", "customerName")).isEqualTo("Hidden customer");
    }

    @Test
    void atMostTen() {
        for (int i = 0; i < 11; i++) {
            customer("Lakshmi", null);
            UUID job = fx.job(shop.id(), UUID.fromString(text(asha, "id")), "ORDER");
            fx.invoice(shop.id(), job, "X" + (char) ('A' + i) + "/26-27/0007", new java.math.BigDecimal("1.00"));
        }
        JsonNode answer = search("Lakshmi");
        assertThat(answer.path("customers")).hasSize(10);
        assertThat(search("7").path("jobs")).hasSize(10);
    }

    @Test
    void anotherShop() {
        Shop theirs = newShop();
        UUID customer = fx.customer(theirs.id());
        db.sql("update customer set name = 'Zebuname', mobile = '+919812345670' where id = :c").param("c", customer).update();
        UUID job = fx.job(theirs.id(), customer, "ORDER");
        fx.invoice(theirs.id(), job, "INV/26-27/0012", new java.math.BigDecimal("1.00"));
        for (String typed : List.of("12", "INV/26-27/0012", "Zebuname", "9812")) {
            JsonNode nothing = search(typed);
            assertThat(nothing.path("customers")).as(typed).isEmpty();
            assertThat(nothing.path("jobs")).as(typed).isEmpty();
        }
    }
}
