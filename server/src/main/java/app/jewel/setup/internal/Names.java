package app.jewel.setup.internal;

import app.jewel.shared.error.ApiException;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;

/** Names the database allows only once. */
public final class Names {

    private Names() {
    }

    /** {@code save} must hold the whole transaction, because the database has already given it up. */
    public static <T> T unique(Supplier<T> save) {
        try {
            return save.get();
        } catch (DuplicateKeyException e) {
            throw new ApiException(409, "NAME_IN_USE");
        }
    }
}
