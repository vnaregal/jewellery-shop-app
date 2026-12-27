package app.jewel.shared.input;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CursorTest {

    private static List<String> parts(String cursor) {
        return Cursor.read(cursor, 2, p -> p);
    }

    @Test
    void roundTrip() {
        String cursor = Cursor.write("ಶ್ರೀ \"Lakshmi\"", "2");
        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        assertThat(parts(cursor)).containsExactly("ಶ್ರೀ \"Lakshmi\"", "2");
        assertThat(parts(null)).isNull();
    }

    @Test
    void unusableOnesAreRefused() {
        String zero = Base64.getUrlEncoder().encodeToString("[\"\\u0000\"]".getBytes(StandardCharsets.UTF_8));
        for (String bad : List.of("%%", "abcd", "", Cursor.write("a", "b"), zero)) {
            assertThatThrownBy(() -> Cursor.read(bad, 1, p -> p)).as(bad).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.fields()).isEqualTo(Map.of("cursor", "INVALID")));
        }
        assertThatThrownBy(() -> Cursor.read(Cursor.write("x"), 1, p -> Instant.parse(p.getFirst())))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void limits() {
        assertThat(Cursor.limit(null)).isEqualTo(30);
        assertThat(Cursor.limit(1)).isEqualTo(1);
        assertThat(Cursor.limit(100)).isEqualTo(100);
        for (int bad : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> Cursor.limit(bad)).isInstanceOf(ApiException.class);
        }
    }
}
