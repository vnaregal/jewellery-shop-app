package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Contract;
import app.jewel.testsupport.HttpTest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** An ID of another shop is as good as one that does not exist (AC-01). A new path with an ID must be added here. */
class OtherShopTest extends HttpTest {

    private static final String API = "/api/v1";
    private static final List<String> TABLES =
            List.of("carat", "category", "membership", "customer", "daily_rate", "shop_settings", "audit_log",
                    "job", "order_item", "price_calculation", "estimate_version", "assignment", "progress_event", "payment", "old_gold", "invoice",
                    "invoice_line", "delivery", "request_key");

    /** One call: its real path, and a body that is good for the row in it. */
    private record Try(String path, Map<String, Object> body) {
    }

    private static final String OF_A_GOLDSMITH = "GET /jobs/assigned/{itemId}";

    private Shop theirs;
    private String theirGoldsmith;
    private UUID theirCustomer;

    private UUID first(String table) {
        return db.sql("select id from " + table + " where tenant_id = :t order by id limit 1").param("t", theirs.id())
                .query(UUID.class).single();
    }

    private Map<String, Try> tries() {
        UUID staff = addMember(theirs.id(), "STAFF").id();
        Map<String, Try> out = new LinkedHashMap<>();
        out.put("PATCH /users/{id}", new Try("/users/" + staff, body(0, "name", "Changed")));
        out.put("POST /users/{id}/sign-out", new Try("/users/" + staff + "/sign-out", null));
        out.put("GET /customers/{id}", new Try("/customers/" + theirCustomer, null));
        out.put("GET /customers/{id}/jobs", new Try("/customers/" + theirCustomer + "/jobs", null));
        out.put("PATCH /customers/{id}", new Try("/customers/" + theirCustomer, body(0, "name", "Changed")));
        out.put("POST /customers/{id}/merge", new Try("/customers/" + fx.customer(theirs.id()) + "/merge",
                body(0, "duplicateId", fx.customer(theirs.id()).toString(), "duplicateVersion", 0)));
        out.put("POST /customers/{id}/hide", new Try("/customers/" + fx.customer(theirs.id()) + "/hide", body(0, "reason", "Asked for it")));
        out.put("GET /orders/{id}", new Try(path(draft(1)), null));
        out.put("PATCH /orders/{id}", new Try(path(draft(1)), body(1)));
        JsonNode toBook = draft(1);
        out.put("POST /orders/{id}/confirm", new Try(path(toBook) + "/confirm",
                body(1, "expectedTotal", toBook.path("balance").path("billTotal").asString(""))));
        out.put("POST /orders/{id}/cancel", new Try(path(draft(1)) + "/cancel", body(1, "reason", "No")));
        Map<String, Object> added = item();
        added.put("version", 2);
        out.put("POST /orders/{id}/items", new Try(path(booked(1)) + "/items", added));
        out.put("PATCH /orders/{id}/items/{itemId}", new Try(itemPath(booked(1)), body(1, "designNotes", "Changed")));
        out.put("POST /orders/{id}/items/{itemId}/estimates", new Try(itemPath(booked(1)) + "/estimates", body(1, "grossWeight", "11")));
        out.put("POST /orders/{id}/items/{itemId}/cancel", new Try(itemPath(booked(2)) + "/cancel", body(1, "reason", "No")));
        out.put("POST /invoices/{id}/cancel", new Try("/invoices/" + billed() + "/cancel", fields("reason", "Wrong")));
        String handedOver = db.sql("select job_id from invoice where id = cast(:i as uuid)").param("i", billed())
                .query(String.class).single();
        out.put("POST /orders/{id}/deliver", new Try("/orders/" + handedOver + "/deliver", body(2, "recipient", "Asha", "approvedCredit",
                db.sql("select total::text from invoice where job_id = cast(:j as uuid)").param("j", handedOver).query(String.class).single())));
        out.put("POST /payments/{id}/refund", new Try("/payments/" + paid() + "/refund", fields("amount", "1", "method", "UPI", "reason", "No")));
        out.put("POST /payments/{id}/reverse", new Try("/payments/" + paid() + "/reverse", fields("reason", "No")));
        out.put("GET /invoices/{id}", new Try("/invoices/" + billed(), null));
        // After the calls that add items, which need an active type and carat.
        out.put("PATCH /settings/carats/{id}", new Try("/settings/carats/" + first("carat"), body(0, "active", false)));
        out.put("PATCH /settings/categories/{id}", new Try("/settings/categories/" + first("category"), body(0, "active", false)));
        Member goldsmith = addMember(theirs.id(), "GOLDSMITH");
        out.put("POST /orders/{id}/items/{itemId}/assign",
                new Try(itemPath(booked(1)) + "/assign", body(1, "goldsmithId", goldsmith.id().toString())));
        out.put("POST /orders/{id}/items/{itemId}/progress", new Try(itemPath(booked(1)) + "/progress", body(1, "note", "Started")));
        String given = itemPath(booked(1));
        assertThat(call("POST", API + given + "/assign", theirs.owner(), body(1, "goldsmithId", goldsmith.id().toString())).status())
                .isEqualTo(200);
        out.put(OF_A_GOLDSMITH, new Try("/jobs/assigned/" + given.substring(given.lastIndexOf('/') + 1), null));
        theirGoldsmith = goldsmith.token();
        String checked = itemPath(booked(1));
        db.sql("update order_item set status = 'QUALITY_CHECK' where id = cast(:id as uuid)")
                .param("id", checked.substring(checked.lastIndexOf('/') + 1)).update();
        out.put("POST /orders/{id}/items/{itemId}/complete", new Try(checked + "/complete", body(1, "grossWeight", "11")));
        out.put("POST /orders/{id}/items/{itemId}/reprice",
                new Try(itemPath(booked(1)) + "/reprice", body(1, "newRate", "11100", "reason", "Old customer")));
        return out;
    }

    /** A new order of theirs. Each call gets its own, so that one call does not get in the way of the next. */
    private JsonNode draft(int items) {
        Response r = save(API + "/orders", theirs.owner(), UUID.randomUUID(), Map.of("customerId", theirCustomer.toString(),
                "items", Collections.nCopies(items, item())));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json();
    }

    private Map<String, Object> item() {
        return fields("categoryId", first("category").toString(), "caratId", first("carat").toString(), "description", "Chain",
                "grossWeight", "10");
    }

    private static String path(JsonNode order) {
        return "/orders/" + order.path("id").asString("");
    }

    private JsonNode booked(int items) {
        JsonNode o = draft(items);
        Response r = save(API + path(o) + "/confirm", theirs.owner(), UUID.randomUUID(),
                body(1, "expectedTotal", o.path("balance").path("billTotal").asString("")));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json();
    }

    /** A payment of theirs, larger than the order. */
    private String paid() {
        Response r = save(API + "/payments", theirs.owner(), UUID.randomUUID(), fields("jobId", path(booked(1)).substring("/orders/".length()),
                "method", "UPI", "amount", "900000", "acknowledge", List.of("MORE_THAN_DUE")));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json().path("payment").path("id").asString("");
    }

    /** A bill of theirs. */
    private String billed() {
        String order = path(booked(1)).substring("/orders/".length());
        db.sql("update order_item set status = 'READY', final_calculation_id = current_calculation_id where job_id = cast(:j as uuid)")
                .param("j", order).update();
        String total = db.sql("update job set status = 'READY' where id = cast(:j as uuid) returning estimate_total")
                .param("j", order).query(java.math.BigDecimal.class).single().toString();
        Response r = save(API + "/invoices", theirs.owner(), UUID.randomUUID(), fields("jobId", order, "expectedTotal", total));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json().path("id").asString("");
    }

    private static String itemPath(JsonNode order) {
        return path(order) + "/items/" + order.path("items").path(0).path("id").asString("");
    }

    private Response tried(String call, Try t, String token) {
        String method = call.substring(0, call.indexOf(' '));
        String body = t.body() == null ? null : JSON.writeValueAsString(t.body());
        return send(method, API + t.path(), token, body, Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private List<String> everything(UUID shop) {
        List<String> out = new ArrayList<>();
        for (String table : TABLES) {
            out.addAll(db.sql("select x::text from " + table + " x where tenant_id = :t order by 1").param("t", shop)
                    .query(String.class).list());
        }
        out.addAll(db.sql("select d.id::text || coalesce(d.revoked_at::text, '') from device d "
                + "join membership m on m.app_user_id = d.app_user_id where m.tenant_id = :t order by 1")
                .param("t", shop).query(String.class).list());
        out.addAll(db.sql("select id::text || coalesce(ended_at::text, '') from session where tenant_id = :t order by 1")
                .param("t", shop).query(String.class).list());
        return out;
    }

    @Test
    void anotherShopsId() {
        Shop mine = newShop();
        theirs = newShop();
        fx.customer(mine.id());
        theirCustomer = fx.customer(theirs.id());
        db.sql("insert into plan (id, name, monthly_price) values (:p, cast(:p as text), 1)")
                .param("p", theirs.id()).update();
        db.sql("insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by) "
                + "values (:t, :t, date '2020-01-01', date '2099-12-31', :t)").param("t", theirs.id()).update();
        assertThat(call("POST", API + "/rates", theirs.owner(), Map.of("caratId", first("carat").toString(), "rate", "11000"))
                .status()).isEqualTo(201);
        Map<String, Try> tries = tries();
        Set<String> documented = Contract.get().calls(false).stream()
                .filter(c -> c.contains("{") && !c.contains("/platform/")).collect(Collectors.toSet());
        assertThat(tries.keySet()).map(c -> c.replace(" ", " " + API)).containsExactlyInAnyOrderElementsOf(documented);

        String myGoldsmith = addMember(mine.id(), "GOLDSMITH").token();
        List<String> before = everything(theirs.id());
        List<String> mineBefore = everything(mine.id());
        tries.forEach((call, t) -> {
            Response r = tried(call, t, call.equals(OF_A_GOLDSMITH) ? myGoldsmith : mine.owner());
            assertThat(r.status() + r.code()).as(call + " " + r.body()).isEqualTo("404NOT_FOUND");
        });
        refused(call("POST", API + "/rates", mine.owner(),
                Map.of("caratId", first("carat").toString(), "rate", "10000")), 404, "NOT_FOUND");
        assertThat(everything(theirs.id())).isEqualTo(before);
        String theirJob = path(booked(1)).substring("/orders/".length());
        before = everything(theirs.id());
        // One of mine and one of theirs is not enough, in either place.
        UUID my = db.sql("select id from customer where tenant_id = :t").param("t", mine.id()).query(UUID.class).single();
        refused(save(API + "/customers/" + my + "/merge", mine.owner(), UUID.randomUUID(),
                body(0, "duplicateId", theirCustomer.toString(), "duplicateVersion", 0)), 404, "NOT_FOUND");
        refused(save(API + "/customers/" + theirCustomer + "/merge", mine.owner(), UUID.randomUUID(),
                body(0, "duplicateId", my.toString(), "duplicateVersion", 0)), 404, "NOT_FOUND");
        Map<String, Map<String, Object>> withAJob = Map.of(
                "/payments", fields("jobId", theirJob, "method", "CASH", "amount", "1"),
                "/invoices", fields("jobId", theirJob, "expectedTotal", "1"),
                "/old-gold", fields("jobId", theirJob, "caratId", first("carat").toString(), "description", "Bangle", "grossWeight", "1"));
        withAJob.forEach((path, body) ->
                refused(save(API + path, mine.owner(), UUID.randomUUID(), body), 404, "NOT_FOUND"));
        assertThat(call("GET", API + "/invoices?jobId=" + theirJob, mine.owner(), null).json().path("items")).isEmpty();
        assertThat(call("GET", API + "/payments?jobId=" + theirJob, mine.owner(), null).json().path("items")).isEmpty();
        assertThat(call("GET", API + "/rates?carat=" + first("carat"), mine.owner(), null).json().path("items")).isEmpty();
        assertThat(everything(theirs.id())).isEqualTo(before);
        assertThat(everything(mine.id())).isEqualTo(mineBefore);

        // The same calls work for the shop the rows belong to, so the bodies above are good.
        tries.forEach((call, t) -> {
            Response r = tried(call, t, call.equals(OF_A_GOLDSMITH) ? theirGoldsmith : theirs.owner());
            assertThat(r.status()).as(call + " " + r.body()).isIn(200, 201, 204);
        });
    }

    @Test
    void platformCallsWithAnUnknownId() {
        String admin = administrator();
        Map<String, Map<String, Object>> bodies = Map.of(
                "PATCH /platform/plans/{id}", body(0, "active", false),
                "PATCH /platform/shops/{id}", body(0, "status", "BLOCKED", "reason", "Not paid"),
                "PATCH /platform/shops/{id}/owner", fields("mobile", "9876543210", "reason", "New number"));
        assertThat(bodies.keySet()).map(c -> c.replace(" ", " " + API)).containsExactlyInAnyOrderElementsOf(
                Contract.get().calls(false).stream().filter(c -> c.contains("{") && c.contains("/platform/")).toList());
        bodies.forEach((call, body) -> refused(call(call.split(" ")[0],
                API + call.split(" ")[1].replace("{id}", UUID.randomUUID().toString()), admin, body), 404, "NOT_FOUND"));
    }
}
