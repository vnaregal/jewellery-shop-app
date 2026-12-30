package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BookingTest extends OrderTest {

    /** AC-02 */
    @Test
    void withoutRate() {
        JsonNode o = draft(item());
        nextMorning();
        refused(confirm(o, "118862.00"), 409, "RATE_MISSING");
        rate("22K", "10000");
        Response r = confirm(o, "118862.00");
        done(r, 200);
        JsonNode booked = r.json();
        assertThat(text(booked, "number")).isEqualTo("ORD-1001");
        assertThat(text(booked, "status")).isEqualTo("BOOKED");
        assertThat(booked.path("rateLocked").asBoolean()).isTrue();
        assertThat(text(booked, "businessDate")).isEqualTo(today().toString());
        assertThat(text(booked, "bookedAt")).isEqualTo(clock.instant().toString());
        assertThat(text(booked, "items", "0", "lockedRate")).isEqualTo("10000.00");
        assertThat(text(booked, "items", "0", "lockedAt")).isEqualTo(clock.instant().toString());
        assertThat(booked.path("items").path(0).path("estimates").size()).isEqualTo(1);
        assertThat(each(booked.path("events"), "newStatus")).containsExactly("DRAFT", "BOOKED");
        assertThat(count("payment")).isZero();
        Audited a = audit(shop.id()).getLast();
        assertThat(a.action()).isEqualTo("ORDER_BOOKED");
        assertThat(text(a.after(), "number")).isEqualTo("ORD-1001");
    }

    /** AC-04 */
    @Test
    void eachCarat() {
        rate("18K", "8182");
        JsonNode booked = book(draft(item(), item("caratId", carat("18K").toString())));
        assertThat(each(booked.path("items"), "lockedRate")).containsExactly("10000.00", "8182.00");
    }

    @Test
    void rateChanged() {
        JsonNode o = draft(item());
        rate("22K", "10300");
        Response r = confirm(o, "118862.00");
        refused(r, 409, "TOTAL_CHANGED");
        String total = text(r.json(), "params", "total");
        assertThat(text(r.json(), "params", "items", "0", "id")).isEqualTo(text(o, "items", "0", "id"));
        assertThat(text(r.json(), "params", "items", "0", "price", "rate")).isEqualTo("10300.00");
        assertThat(read(o)).isEqualTo(o);
        assertThat(count("number_series") + audit(shop.id()).size()).isZero();

        Response again = confirm(o, total);
        done(again, 200);
        assertThat(text(again.json(), "balance", "billTotal")).isEqualTo(total);
        assertThat(each(again.json().path("items").path(0).path("estimates"), "price", "rate"))
                .containsExactly("10000.00", "10300.00");
    }

    /** AC-03 */
    @Test
    void laterRate() {
        JsonNode booked = book(draft(item()));
        nextMorning();
        rate("22K", "10300");
        assertThat(read(booked)).isEqualTo(booked);
    }

    /** The answer was lost on the way, so the app sends the same call again. */
    @Test
    void lostAnswer() {
        JsonNode o = draft(item());
        UUID key = UUID.randomUUID();
        Map<String, Object> body = body(o.path("version").asInt(), "expectedTotal", "118862.00");
        Response first = save(path(o) + "/confirm", staff.token(), key, body);
        done(first, 200);
        db.sql("update job set version = version + 1 where id = :id").param("id", UUID.fromString(text(o, "id"))).update();
        Response again = save(path(o) + "/confirm", staff.token(), key, body);
        done(again, 200);
        assertThat(again.json()).isEqualTo(first.json());
        refused(save(path(draft(item())) + "/confirm", staff.token(), key, body), 409, "KEY_REUSED");
    }

    /** The draft's rate counts only on the day it was entered. */
    @Test
    void midnight() {
        ZonedDateTime now = clock.instant().atZone(INDIA);
        later(Duration.between(now, now.plusDays(1).with(LocalTime.of(23, 50))));
        rate("22K", "10000");
        JsonNode o = draft(item());
        later(Duration.ofMinutes(20));
        refused(confirm(o, "118862.00"), 409, "RATE_MISSING");
    }

    @Test
    void refusedBookings() {
        JsonNode o = draft(item());
        planUntil(today().minusDays(1));
        refused(confirm(o, "118862.00"), 403, "PLAN_EXPIRED");
        planUntil(today());
        refused(confirm(o, "x"), 400, "FIELD_INVALID");
        JsonNode booked = book(o);
        refused(confirm(o, "118862.00"), 409, "VERSION_CHANGED");
        refused(confirm(booked, "118862.00"), 409, "STEP_NOT_ALLOWED");
        refused(call("PATCH", path(booked), staff.token(), body(booked.path("version").asInt())), 409, "STEP_NOT_ALLOWED");
    }

    @Test
    void numbersHaveNoGap() {
        Queue<Map.Entry<JsonNode, String>> drafts = new ConcurrentLinkedQueue<>();
        IntStream.range(0, 20).forEach(i -> drafts.add(Map.entry(draft(item()), i % 4 == 0 ? "1.00" : "118862.00")));
        List<Response> answers = atOnce(20, () -> {
            var next = drafts.remove();
            return saveNewWhenBusyAgain(path(next.getKey()) + "/confirm", staff.token(),
                    body(next.getKey().path("version").asInt(), "expectedTotal", next.getValue()));
        });
        assertThat(answers.stream().filter(r -> r.status() == 200).map(r -> text(r.json(), "number")))
                .containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1001, 1015).mapToObj(n -> "ORD-" + n).toList());
        assertThat(answers.stream().filter(r -> r.status() != 200).map(Response::code)).hasSize(5).containsOnly("TOTAL_CHANGED");
    }

    @Test
    void oneDraftTwice() {
        JsonNode o = draft(item());
        List<Response> answers = atOnce(2, () -> confirm(o, "118862.00"));
        assertThat(answers).extracting(r -> r.status() == 200 ? "200" : r.code()).containsExactlyInAnyOrder("200", "VERSION_CHANGED");
        assertThat(text(book(draft(item())), "number")).isEqualTo("ORD-1002");
    }
}
