package app.jewel.orders;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ProgressTest extends OrderTest {

    private Response progress(JsonNode order, String token, Object... fields) {
        return change(order, 0, "/progress", token, fields);
    }

    private JsonNode stepped(JsonNode order, Object... fields) {
        Response r = progress(order, staff.token(), fields);
        done(r, 200);
        return r.json();
    }

    @Test
    void throughTheWorkshop() {
        JsonNode o = book(draft(item(), item()));
        refused(progress(o, staff.token(), "newStatus", "QUALITY_CHECK"), 409, "STEP_NOT_ALLOWED");
        o = stepped(o, "newStatus", "IN_PROGRESS");
        assertThat(text(o, "status")).isEqualTo("IN_PROGRESS");
        o = stepped(o, "newStatus", "QUALITY_CHECK", "note", "Polished");
        refused(progress(o, staff.token(), "newStatus", "IN_PROGRESS"), 422, "NOTE_NEEDED");
        refused(progress(o, staff.token(), "newStatus", "READY"), 409, "STEP_NOT_ALLOWED");
        refused(progress(o, staff.token(), "newStatus", "CANCELLED"), 409, "STEP_NOT_ALLOWED");
        o = stepped(o, "newStatus", "IN_PROGRESS", "note", "Clasp is loose");
        assertThat(each(o.path("events"), "newStatus")).containsExactly("DRAFT", "BOOKED", "IN_PROGRESS", "IN_PROGRESS",
                "QUALITY_CHECK", "IN_PROGRESS"); // the item's first step and the order's
        JsonNode last = o.path("events").path(5);
        assertThat(text(last, "oldStatus") + " " + text(last, "note")).isEqualTo("QUALITY_CHECK Clasp is loose");
        assertThat(text(last, "itemId")).isEqualTo(text(o, "items", "0", "id"));
        assertThat(text(o, "items", "1", "status")).isEqualTo("PENDING");
    }

    @Test
    void onlyANote() {
        JsonNode o = book(draft(item()));
        refused(progress(o, staff.token()), 422, "NOTE_NEEDED");
        JsonNode next = stepped(o, "note", "Customer called\nabout the clasp");
        JsonNode event = next.path("events").path(2);
        assertThat(text(event, "oldStatus") + ">" + text(event, "newStatus")).isEqualTo("PENDING>PENDING");
        assertThat(next.path("items")).isEqualTo(o.path("items"));
        assertThat(next.path("version")).isEqualTo(o.path("version"));
        ready(next, 0);
        assertThat(stepped(read(next), "note", "Packed").path("events").size()).isEqualTo(4);
    }

    @Test
    void refusedSteps() {
        JsonNode draft = draft(item());
        refused(progress(draft, staff.token(), "newStatus", "IN_PROGRESS"), 409, "STEP_NOT_ALLOWED");
        JsonNode o = book(draft);
        refused(progress(o, staff.token(), "newStatus", "DONE"), 400, "FIELD_INVALID");
        refused(progress(o, staff.token(), "note", "x".repeat(1001)), 400, "FIELD_INVALID");
        stepped(o, "newStatus", "IN_PROGRESS");
        refused(progress(o, staff.token(), "newStatus", "IN_PROGRESS"), 409, "VERSION_CHANGED");
    }
}
