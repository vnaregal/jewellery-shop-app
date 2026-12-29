package app.jewel.directory;

import app.jewel.billing.BillingTest;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The shop of {@link BillingTest}, with calls for its customers. */
abstract class DirectoryTest extends BillingTest {

    protected static final String CUSTOMERS = API + "/customers";

    /** Added by staff. */
    protected JsonNode customer(String name, String mobile, Object... more) {
        Map<String, Object> body = fields("name", name);
        if (mobile != null) {
            body.put("mobile", mobile);
        }
        body.putAll(fields(more));
        Response r = saveNew(CUSTOMERS, staff.token(), body);
        done(r, 201);
        return r.json();
    }

    protected JsonNode person(JsonNode customer) {
        Response r = call("GET", CUSTOMERS + "/" + text(customer, "id"), staff.token(), null);
        done(r, 200);
        return r.json();
    }

    /** What is printed on the bill. The payments shown with it belong to the customer of today. */
    protected JsonNode printed(String bill) {
        Response r = call("GET", INVOICES + "/" + bill, staff.token(), null);
        done(r, 200);
        return ((tools.jackson.databind.node.ObjectNode) r.json()).without("payments");
    }

    /** An estimate for this customer. */
    protected JsonNode orderFor(JsonNode customer, Object... more) {
        this.customer = UUID.fromString(text(customer, "id"));
        return draft(item(more));
    }

    /** By the owner, with the versions these answers show. */
    protected Response merge(JsonNode kept, JsonNode duplicate) {
        return saveNew(CUSTOMERS + "/" + text(kept, "id") + "/merge", shop.owner(), merging(kept, duplicate));
    }

    protected static Map<String, Object> merging(JsonNode kept, JsonNode duplicate) {
        return body(kept.path("version").asInt(), "duplicateId", text(duplicate, "id"),
                "duplicateVersion", duplicate.path("version").asInt());
    }

    /** By the owner, with the version this answer shows. */
    protected Response hide(JsonNode customer) {
        return saveNew(CUSTOMERS + "/" + text(customer, "id") + "/hide", shop.owner(),
                body(customer.path("version").asInt(), "reason", "Asked for it"));
    }

    /** Merges them as they are now. */
    protected JsonNode merged(JsonNode kept, JsonNode duplicate) {
        Response r = merge(person(kept), person(duplicate));
        done(r, 200);
        return r.json();
    }
}
