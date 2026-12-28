package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Two saves of one record at the same moment: one is saved, the other is told. SettingsTest does the same for settings. */
class SameMomentTest extends HttpTest {

    private static final String API = "/api/v1";

    @Test
    void onlyOneIsSaved() {
        Shop shop = newShop();
        String admin = administrator();
        UUID plan = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price) values (:id, :n, 999)").param("id", plan)
                .param("n", "Plan " + plan).update();
        UUID staff = addMember(shop.id(), "STAFF").id();
        UUID customer = fx.customer(shop.id());
        assertAll(
                () -> twice("carat", first("carat", shop), "/settings/carats/", shop.owner(), "active", false),
                () -> twice("category", first("category", shop), "/settings/categories/", shop.owner(), "makingRate", "500"),
                () -> twice("membership", staff, "/users/", shop.owner(), "name", "Changed"),
                () -> twice("customer", customer, "/customers/", shop.owner(), "name", "Changed"),
                () -> twice("plan", plan, "/platform/plans/", admin, "monthlyPrice", "1200"),
                () -> twice("tenant", shop.id(), "/platform/shops/", admin, "status", "BLOCKED", "reason", "Not paid"));
    }

    private UUID first(String table, Shop shop) {
        return db.sql("select id from " + table + " where tenant_id = :t order by id limit 1").param("t", shop.id())
                .query(UUID.class).single();
    }

    /** Holds the row until both calls have read it and wait to change it, so that neither can see the other's save. */
    private void twice(String table, UUID id, String path, String token, Object... fields) throws Exception {
        try (Connection c = TestDb.get().owner().getConnection(); ExecutorService pool = Executors.newFixedThreadPool(2)) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("select 1 from " + table + " where id = '" + id + "' for update");
            }
            List<Future<Response>> calls;
            try {
                calls = List.of(pool.submit(() -> call("PATCH", API + path + id, token, body(0, fields))),
                        pool.submit(() -> call("PATCH", API + path + id, token, body(0, fields))));
                waitForTwo(table);
            } finally {
                c.rollback();
                c.setAutoCommit(true);
            }
            assertThat(List.of(answer(calls.get(0)), answer(calls.get(1)))).as(table)
                    .containsExactlyInAnyOrder("200", "409 VERSION_CHANGED");
        }
        assertThat(db.sql("select version from " + table + " where id = :id").param("id", id).query(Integer.class).single())
                .as(table).isEqualTo(1);
    }

    private static String answer(Future<Response> call) throws Exception {
        Response r = call.get(30, TimeUnit.SECONDS);
        return r.status() == 200 ? "200" : r.status() + " " + r.code();
    }

    private void waitForTwo(String table) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (db.sql("select count(distinct l.pid) from pg_locks l join pg_stat_activity a on a.pid = l.pid "
                    + "where not l.granted and a.datname = current_database()").query(Integer.class).single() == 2) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError(table + ": the two calls did not both wait");
    }
}
