package app.jewel.directory;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.LogCapture;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Nothing that names a person or that somebody typed is logged, also when a call is refused. */
class DirectoryPrivacyTest extends DirectoryTest {

    private static final List<String> SECRET = List.of("zebu", "9812345670", "QWXYZ1234K", "ABCDE1234F", "INV/26-27/9812");

    private static boolean secret(String text) {
        return SECRET.stream().anyMatch(s -> text.toLowerCase().contains(s.toLowerCase()));
    }

    @Test
    void nothingPersonal() {
        try (LogCapture log = new LogCapture()) {
            JsonNode kept = customer("Zebuname", "9812345670", "address", "Zebustreet", "email", "zebu@example.com");
            JsonNode duplicate = customer("Zebuother", "9812345670", "address", "Zebuelsewhere", "pan", PAN, "gstin", "29ABCDE1234F1ZW");
            orderFor(duplicate);
            merged(kept, duplicate);
            refused(merge(kept, duplicate), 409, "CUSTOMER_CLOSED");
            for (String typed : List.of("Zebuname", "9812345670", PAN, "INV/26-27/9812")) {
                done(call("GET", API + "/search?text=" + typed, staff.token(), null), 200);
            }
            refused(call("GET", API + "/search?text=" + "Zebu".repeat(30), staff.token(), null), 400, "FIELD_INVALID");
            done(call("GET", CUSTOMERS + "/" + text(kept, "id") + "/jobs", staff.token(), null), 200);
            String hide = CUSTOMERS + "/" + text(kept, "id") + "/hide";
            refused(saveNew(hide, shop.owner(), body(person(kept).path("version").asInt(), "reason", "Zebureason")), 409, "JOBS_OPEN");
            db.sql("update job set status = 'CANCELLED', closed_at = now(), estimate_total = 0 where tenant_id = :t").param("t", shop.id()).update();
            done(saveNew(hide, shop.owner(), body(person(kept).path("version").asInt(), "reason", "Zebureason")), 200);
            call("GET", "/test/fail", null, null); // proves that the capture works

            assertThat(log.lines()).anyMatch(l -> l.contains("secret"));
            assertThat(log.lines()).noneMatch(DirectoryPrivacyTest::secret);
        }
        assertThat(audit(shop.id())).hasSizeGreaterThan(1).noneMatch(a -> secret(a.before().toString() + a.after()));
        assertThat(audit(shop.id()).getLast().reason()).isEqualTo("Zebureason");
    }
}
