package app.jewel.shared.input;

import java.util.List;
import java.util.function.Function;

/** One page of a list. {@code nextCursor} is null on the last one. */
public record Page<T>(List<T> items, String nextCursor) {

    /** {@code rows} holds one row more than the limit when there is another page. */
    public static <T> Page<T> of(List<T> rows, int limit, Function<T, String> cursorOf) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        List<T> shown = List.copyOf(rows.subList(0, limit));
        return new Page<>(shown, cursorOf.apply(shown.getLast()));
    }
}
