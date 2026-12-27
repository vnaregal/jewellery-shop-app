package app.jewel.shared.input;

import app.jewel.shared.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

/** Marks the last row of a page, so that rows added meanwhile do not shift the next one (LLD 8.1). */
public final class Cursor {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int USUAL = 30;
    private static final int MOST = 100;

    private Cursor() {
    }

    public static String write(String... parts) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(parts));
    }

    /** Null for the first page. Anything {@code convert} throws means that the cursor is not one of ours. */
    public static <T> T read(String cursor, int parts, Function<List<String>, T> convert) {
        if (cursor == null) {
            return null;
        }
        try {
            String[] read = JSON.readValue(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8),
                    String[].class);
            List<String> list = List.of(read);
            if (list.size() == parts && list.stream().allMatch(p -> Text.isStorable(p, false))) {
                return convert.apply(list);
            }
        } catch (RuntimeException e) {
            // refused below
        }
        throw ApiException.invalidField("cursor");
    }

    public static int limit(Integer asked) {
        if (asked == null) {
            return USUAL;
        }
        if (asked < 1 || asked > MOST) {
            throw ApiException.invalidField("limit");
        }
        return asked;
    }
}
