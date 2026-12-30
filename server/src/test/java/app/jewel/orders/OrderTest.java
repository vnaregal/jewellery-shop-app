package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/**
 * A registered shop with 3% GST on every part, 22K at 10000 today, and one ornament type "Chain" that usually has 8%
 * wastage and a making rate of 500. An owner, a staff member and a goldsmith are signed in.
 */
public abstract class OrderTest extends HttpTest {

    protected static final String API = "/api/v1";
    protected static final String ORDERS = API + "/orders";
    protected static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    protected Shop shop;
    protected Member staff;
    protected Member ravi;
    protected UUID customer;
    protected UUID chain;

    @BeforeEach
    void aShopWithRates() {
        shop = newShop();
        staff = addMember(shop.id(), "STAFF");
        ravi = addMember(shop.id(), "GOLDSMITH");
        customer = fx.customer(shop.id());
        chain = db.sql("""
                update category set name_kn = 'ಸರ', wastage_value = 8, making_rate = 500 where tenant_id = :t returning id
                """).param("t", shop.id()).query(UUID.class).single();
        settings("gstin = '29ABCDE1234F1ZW'");
        for (String part : List.of("METAL", "MAKING", "STONE", "HALLMARK", "OTHER")) {
            gst(part, "3", LocalDate.of(2020, 1, 1));
        }
        rate("22K", "10000");
        planUntil(LocalDate.of(2099, 12, 31));
    }

    protected LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), INDIA);
    }

    protected void settings(String set) {
        db.sql("update shop_settings set " + set + " where tenant_id = :t").param("t", shop.id()).update();
    }

    protected void gst(String part, String percent, LocalDate from) {
        db.sql("insert into tax_rule (tenant_id, work_type, component, gst_rate, effective_from) "
                + "values (:t, 'JEWELLERY', :c, :r, :from)").param("t", shop.id()).param("c", part)
                .param("r", new BigDecimal(percent)).param("from", from).update();
    }

    protected UUID carat(String code) {
        return db.sql("select id from carat where tenant_id = :t and code = :c").param("t", shop.id()).param("c", code)
                .query(UUID.class).single();
    }

    /** Enters today's rate. */
    protected void rate(String carat, String rate) {
        db.sql("insert into daily_rate (tenant_id, carat_id, business_date, rate, entered_by, entered_at) "
                + "values (:t, :c, :day, :r, :by, :now)").param("t", shop.id()).param("c", carat(carat))
                .param("day", today()).param("r", new BigDecimal(rate)).param("by", shop.ownerId())
                .param("now", clock.instant().atOffset(ZoneOffset.UTC)).update();
    }

    /** Sessions end after 15 minutes without a call, so a test that moves the clock signs everybody in again. */
    protected void later(java.time.Duration time) {
        clock.advance(time);
        shop = new Shop(shop.id(), shop.ownerId(), shop.ownerMobile(), tokenOf(shop.ownerId()));
        staff = new Member(staff.id(), staff.mobile(), tokenOf(staff.id()));
        ravi = new Member(ravi.id(), ravi.mobile(), tokenOf(ravi.id()));
    }

    protected void nextMorning() {
        later(java.time.Duration.ofDays(1));
    }

    /** The chain of the SRS: 10.500 g with 0.500 g of stones worth 2000. Its price is 118862.00. */
    protected Map<String, Object> item(Object... more) {
        Map<String, Object> out = fields("categoryId", chain.toString(), "caratId", carat("22K").toString(),
                "description", "Rope chain", "grossWeight", "10.500", "stoneWeight", "0.500", "stoneValue", "2000");
        out.putAll(fields(more));
        return out;
    }

    @SafeVarargs
    protected final Response create(String token, Map<String, Object>... items) {
        return save(ORDERS, token, UUID.randomUUID(), fields("customerId", customer.toString(), "items", List.of(items)));
    }

    /** A new draft made by staff. */
    @SafeVarargs
    protected final JsonNode draft(Map<String, Object>... items) {
        Response r = create(staff.token(), items);
        done(r, 201);
        return r.json();
    }

    protected Response confirm(JsonNode order, String total) {
        return save(path(order) + "/confirm", staff.token(), UUID.randomUUID(),
                body(order.path("version").asInt(), "expectedTotal", total));
    }

    protected JsonNode book(JsonNode draft) {
        Response r = confirm(draft, text(draft, "balance", "billTotal"));
        done(r, 200);
        return r.json();
    }

    protected static String path(JsonNode order) {
        return ORDERS + "/" + text(order, "id");
    }

    /** A save with a new key. */
    protected Response saveNew(String path, String token, Object body) {
        return save(path, token, UUID.randomUUID(), body);
    }

    /** As the app does: when others took too long, the same request with the same key goes again. For many calls at one moment. */
    protected Response saveNewWhenBusyAgain(String path, String token, Object body) {
        UUID key = UUID.randomUUID();
        Response r = save(path, token, key, body);
        for (int again = 0; again < 5 && r.code().equals("BUSY"); again++) {
            r = save(path, token, key, body);
        }
        return r;
    }

    /** One of the item calls, with the version the item has in {@code order}. */
    protected Response change(JsonNode order, int item, String call, String token, Object... fields) {
        JsonNode i = order.path("items").path(item);
        return saveNew(path(order) + "/items/" + text(i, "id") + call, token, body(i.path("version").asInt(), fields));
    }

    /** Finishes an item without the calls for it: its estimate becomes its final price. */
    protected void ready(JsonNode order, int item) {
        UUID id = UUID.fromString(text(order, "id"));
        db.sql("update order_item set status = 'READY', final_calculation_id = current_calculation_id, version = version + 1 "
                + "where id = :i").param("i", UUID.fromString(text(order, "items", String.valueOf(item), "id"))).update();
        db.sql("update job set version = version + 1, status = case when exists (select 1 from order_item "
                + "where job_id = :j and status not in ('READY', 'CANCELLED')) then 'IN_PROGRESS' else 'READY' end where id = :j")
                .param("j", id).update();
    }

    /** Holds the order until both calls wait for it, so that they really meet. */
    protected List<Response> together(JsonNode order, Callable<Response> one, Callable<Response> two) throws Exception {
        return togetherOn("job where id = '" + text(order, "id") + "'", one, two);
    }

    /** The same for another row, such as {@code customer where id = '...'}. */
    protected List<Response> togetherOn(String row, Callable<Response> one, Callable<Response> two) throws Exception {
        List<Response> out = new ArrayList<>();
        try (Connection c = TestDb.get().owner().getConnection(); ExecutorService pool = Executors.newFixedThreadPool(2)) {
            c.setAutoCommit(false);
            try (var s = c.createStatement()) {
                s.execute("select 1 from " + row + " for update");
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

    /** How many calls wait for a lock now. */
    protected int waiting() {
        return db.sql("select count(distinct l.pid) from pg_locks l join pg_stat_activity a on a.pid = l.pid "
                + "where not l.granted and a.datname = current_database()").query(Integer.class).single();
    }

    private void waitForTwo() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            if (waiting() == 2) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The two calls did not both wait");
    }

    protected JsonNode read(JsonNode order) {
        Response r = call("GET", path(order), staff.token(), null);
        done(r, 200);
        return r.json();
    }

    protected static List<String> each(JsonNode list, String... path) {
        return list.values().stream().map(n -> text(n, path)).toList();
    }

    /** The plan of the shop ends on this day. */
    protected void planUntil(LocalDate day) {
        UUID plan = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price) values (:id, :n, 1)").param("id", plan).param("n", "P " + plan).update();
        db.sql("delete from subscription where tenant_id = :t").param("t", shop.id()).update();
        db.sql("insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by) "
                + "values (:t, :p, date '2020-01-01', :end, :p)").param("t", shop.id()).param("p", plan).param("end", day).update();
    }

    protected static void done(Response r, int status) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
    }

    protected static String text(JsonNode node, String... path) {
        for (String p : path) {
            node = p.matches("[0-9]+") ? node.path(Integer.parseInt(p)) : node.path(p);
        }
        return node.asString(null);
    }

    protected int count(String table) {
        return db.sql("select count(*) from " + table + " where tenant_id = :t").param("t", shop.id())
                .query(Integer.class).single();
    }
}
