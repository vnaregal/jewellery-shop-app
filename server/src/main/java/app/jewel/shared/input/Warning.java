package app.jewel.shared.input;

import java.util.List;
import java.util.UUID;

/** Something to tell the person about a record that was saved all the same. */
public record Warning(String code, String field, List<Match> matches) {

    /** A record the new one may repeat. */
    public record Match(UUID id, String name) {
    }

    public Warning(String code, String field) {
        this(code, field, List.of());
    }
}
