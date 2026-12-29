package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.LogCapture;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Free text and names of an order stay out of the log, for saves that work and saves that are refused (LLD 11). */
class OrderLogPrivacyTest extends OrderTest {

    @Test
    void nothingPrivateIsLogged() {
        db.sql("update customer set name = 'Zebulonia' where id = :id").param("id", customer).update();
        try (LogCapture log = new LogCapture()) {
            Map<String, Object> wanted = item("description", "Zebudescription", "designNotes", "Zebunotes", "makingRate", "600",
                    "reason", "Zebureason", "stoneValue", null, "stones", List.of(Map.of("name", "Zebustone", "value", "2000")));
            Response r = create(shop.owner(), wanted);
            done(r, 201);
            refused(create(staff.token(), wanted), 403, "OWNER_ONLY");
            wanted.put("grossWeight", "Zebuweight");
            refused(create(shop.owner(), wanted), 400, "FIELD_INVALID");
            JsonNode o = book(r.json());
            refused(confirm(r.json(), "1"), 409, "VERSION_CHANGED");
            done(change(o, 0, "/assign", staff.token(), "goldsmithId", ravi.id().toString()), 200);
            o = read(o);
            done(change(o, 0, "/progress", ravi.token(), "newStatus", "IN_PROGRESS", "note", "Zebunote"), 200);
            refused(change(o, 0, "/progress", ravi.token(), "newStatus", "IN_PROGRESS", "note", "Zebunote"), 409, "VERSION_CHANGED");
            o = read(o);
            done(change(o, 0, "/reprice", shop.owner(), "newRate", "10100", "reason", "Zebureason"), 200);
            refused(change(read(o), 0, "/reprice", shop.owner(), "newRate", "x", "reason", "Zebureason"), 400, "FIELD_INVALID");
            refused(change(read(o), 0, "/cancel", staff.token(), "reason", "Zebureason"), 409, "LAST_ITEM");
            done(call("GET", ORDERS, staff.token(), null), 200);
            done(call("GET", API + "/jobs/assigned", ravi.token(), null), 200);
            int version = read(o).path("version").asInt();
            done(save(path(o) + "/cancel", staff.token(), UUID.randomUUID(), body(version, "reason", "Zebureason")), 200);
            refused(saveNew(path(o) + "/cancel", staff.token(), body(version, "reason", "Zebureason")), 409, "VERSION_CHANGED");
            call("GET", "/test/fail", null, null); // proves that the capture works

            assertThat(log.lines()).anyMatch(l -> l.contains("secret"));
            assertThat(log.lines()).noneMatch(l -> l.contains("Zebu"));
        }
    }
}
