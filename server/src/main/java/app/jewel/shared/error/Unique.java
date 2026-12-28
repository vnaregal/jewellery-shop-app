package app.jewel.shared.error;

import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;

/** Turns the database's refusal of a repeated value into an answer the app can explain. */
public final class Unique {

    private Unique() {
    }

    /** {@code save} must hold the whole transaction, because the database has already given it up. */
    public static <T> T or(String code, Supplier<T> save) {
        try {
            return save.get();
        } catch (DuplicateKeyException e) {
            throw new ApiException(409, code);
        }
    }
}
