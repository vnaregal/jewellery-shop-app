package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.TestDb;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Two people work on one order at the same moment. */
class TogetherTest extends OrderTest {

    /** Holds the order until both calls wait for it, so that they really meet. */
    private List<Response> together(JsonNode order, Callable<Response> one, Callable<Response> two) throws Exception {
        List<Response> out = new ArrayList<>();
        try (Connection c = TestDb.get().owner().getConnection(); ExecutorService pool = Executors.newFixedThreadPool(2)) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("select 1 from job where id = '" + text(order, "id") + "' for update");
            }
            List<Future<Response>> calls;
            try {
                calls = List.of(pool.submit(one), pool.submit(two));
                waitForTwo();
            } finally {
                c.rollback();
                c.setAutoCommit(true);
            }
            for (Future<Response> call : calls) {
                out.add(call.get(30, TimeUnit.SECONDS));
            }
        }
        return out;
    }

    private void waitForTwo() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            if (db.sql("select count(distinct l.pid) from pg_locks l join pg_stat_activity a on a.pid = l.pid "
                    + "where not l.granted and a.datname = current_database()").query(Integer.class).single() == 2) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The two calls did not both wait");
    }

    private JsonNode checked(JsonNode order, int item) {
        done(change(order, item, "/progress", staff.token(), "newStatus", "IN_PROGRESS"), 200);
        done(change(read(order), item, "/progress", staff.token(), "newStatus", "QUALITY_CHECK"), 200);
        return read(order);
    }

    @Test
    void bothLastItemsCompleted() throws Exception {
        JsonNode o = checked(checked(book(draft(item(), item())), 0), 1);
        List<Response> answers = together(o, () -> change(o, 0, "/complete", staff.token(), "grossWeight", "10.900"),
                () -> change(o, 1, "/complete", staff.token(), "grossWeight", "10.900"));
        answers.forEach(r -> done(r, 200));
        JsonNode now = read(o);
        assertThat(text(now, "status")).isEqualTo("READY");
        assertThat(text(now, "balance", "billTotal")).isEqualTo("247068.00"); // 2 x 123534.08, rounded once
        assertThat(each(now.path("events"), "newStatus").stream().filter("READY"::equals)).hasSize(3);
    }

    @Test
    void bookedAndCancelled() throws Exception {
        JsonNode o = draft(item());
        int version = o.path("version").asInt();
        List<Response> answers = together(o, () -> confirm(o, "118862.00"),
                () -> saveNew(path(o) + "/cancel", shop.owner(), body(version, "reason", "Changed their mind")));
        assertThat(answers).extracting(r -> r.status() == 200 ? "200" : r.code())
                .containsExactlyInAnyOrder("200", "VERSION_CHANGED");
        JsonNode now = read(o);
        boolean booked = answers.getFirst().status() == 200;
        assertThat(text(now, "status")).isEqualTo(booked ? "BOOKED" : "CANCELLED");
        assertThat(now.path("number").isNull()).isEqualTo(!booked);
        assertThat(text(book(draft(item())), "number")).isEqualTo(booked ? "ORD-1002" : "ORD-1001");
    }

    /** Whoever comes first wins, but a goldsmith who lost the item never leaves a step behind. */
    @Test
    void takenAwayWhileHeWrites() throws Exception {
        Member kiran = addMember(shop.id(), "GOLDSMITH");
        JsonNode booked = book(draft(item()));
        done(change(booked, 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 200);
        JsonNode o = read(booked);
        List<Response> answers = together(o,
                () -> change(o, 0, "/assign", staff.token(), "goldsmithId", kiran.id().toString()),
                () -> change(o, 0, "/progress", ravi.token(), "note", "Started"));
        done(answers.getFirst(), 200); // a note alone does not change the version
        List<String> notes = each(read(o).path("events"), "note");
        if (answers.get(1).status() == 200) {
            assertThat(notes).contains("Started");
        } else {
            refused(answers.get(1), 404, "NOT_FOUND");
            assertThat(notes).doesNotContain("Started");
        }
        assertThat(text(read(o), "items", "0", "goldsmithId")).isEqualTo(kiran.id().toString());
    }
}
