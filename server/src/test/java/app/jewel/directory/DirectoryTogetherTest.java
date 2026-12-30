package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/** A record is closed while somebody else works with it. One of them is told, and no work is left with a closed record. */
class DirectoryTogetherTest extends DirectoryTest {

    private JsonNode kept;
    private JsonNode duplicate;

    @BeforeEach
    void twoRecords() {
        kept = customer("Asha", null);
        duplicate = customer("Asha H", null);
    }

    @AfterEach
    void noWorkForAClosedRecord() {
        assertThat(db.sql("select count(*) from job j join customer c on c.tenant_id = j.tenant_id and c.id = j.customer_id "
                + "where j.tenant_id = :t and (c.merged_into_id is not null or c.hidden_at is not null)").param("t", shop.id())
                .query(Integer.class).single()).isZero();
        assertThat(db.sql("select count(*) from customer c join customer k on k.tenant_id = c.tenant_id and k.id = c.merged_into_id "
                + "where c.tenant_id = :t and k.merged_into_id is not null").param("t", shop.id()).query(Integer.class).single()).isZero();
    }

    private static String row(JsonNode customer) {
        return "customer where id = '" + text(customer, "id") + "'";
    }

    private static List<String> results(List<Response> answers) {
        return answers.stream().map(r -> r.status() < 300 ? "ok" : r.code()).toList();
    }

    private Response newOrder(JsonNode customer) {
        return saveNew(ORDERS, staff.token(), fields("customerId", text(customer, "id"), "items", List.of(item())));
    }

    @Test
    void mergedAndANewOrder() throws Exception {
        assertThat(results(togetherOn(row(duplicate), () -> merge(kept, duplicate), () -> newOrder(duplicate))))
                .isIn(List.of("ok", "FIELD_INVALID"), List.of("VERSION_CHANGED", "ok"));
    }

    /** The cash of both records counts together from the moment they are one. */
    @Test
    void mergedAndPaidInCash() throws Exception {
        settings("pan_limit = 9000000");
        paid(book(orderFor(kept, "grossWeight", "50")), "CASH", "150000");
        JsonNode order = book(orderFor(duplicate, "grossWeight", "50"));
        List<Response> answers = together(order, () -> merge(kept, duplicate), () -> pay(order, "CASH", "150000"));
        assertThat(results(answers)).isIn(List.of("ok", "ok"), List.of("ok", "CASH_LIMIT"));
        assertThat(text(read(order), "customerId")).isEqualTo(text(kept, "id"));
        assertThat(count("payment")).isEqualTo(answers.getLast().status() == 201 ? 2 : 1);
    }

    @Test
    void mergedBothWays() throws Exception {
        assertThat(results(togetherOn(row(kept), () -> merge(kept, duplicate), () -> merge(duplicate, kept))))
                .containsExactlyInAnyOrder("ok", "CUSTOMER_CLOSED");
    }

    /** An older record of the duplicate is used in another merge. */
    @Test
    void mergedWithAnOldRecord() throws Exception {
        JsonNode old = customer("Asha K", null);
        merged(duplicate, old);
        JsonNode now = person(duplicate);
        assertThat(results(togetherOn(row(old), () -> merge(kept, now), () -> merge(person(old), kept))))
                .containsExactly("ok", "CUSTOMER_CLOSED");
    }

    @Test
    void mergedAndHidden() throws Exception {
        assertThat(results(togetherOn(row(duplicate), () -> merge(kept, duplicate), () -> hide(duplicate))))
                .containsExactlyInAnyOrder("ok", "CUSTOMER_CLOSED");
    }

    @Test
    void hiddenAndANewOrder() throws Exception {
        assertThat(results(togetherOn(row(kept), () -> hide(kept), () -> newOrder(kept))))
                .isIn(List.of("ok", "FIELD_INVALID"), List.of("VERSION_CHANGED", "ok"));
    }
}
