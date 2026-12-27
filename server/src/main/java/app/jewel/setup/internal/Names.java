package app.jewel.setup.internal;

import app.jewel.shared.error.ApiException;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;

/** What the database allows only once in a shop. */
public final class Names {

    private Names() {
    }

    /** {@code save} must hold the whole transaction, because the database has already given it up. */
    public static <T> T unique(Supplier<T> save) {
        return unique("NAME_IN_USE", save);
    }

    public static <T> T unique(String code, Supplier<T> save) {
        try {
            return save.get();
        } catch (DuplicateKeyException e) {
            throw new ApiException(409, code);
        }
    }
}
