package app.jewel.shared.input;

import app.jewel.shared.error.ApiException;
import java.util.UUID;

/** The key the app makes for one Save (LLD 5.2). */
public final class RequestKey {

    public static final String HEADER = "Idempotency-Key";

    private RequestKey() {
    }

    public static UUID parse(String header) {
        UUID key = Ids.parse(header);
        if (key == null) {
            throw ApiException.invalidField(HEADER);
        }
        return key;
    }
}
