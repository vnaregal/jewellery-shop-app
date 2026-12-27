package app.jewel.signin;

import java.util.List;
import java.util.UUID;

/**
 * A new session. {@code phoneKey} is given once, when the first PIN is set, and is null otherwise.
 * {@code platform} says that this person may also choose the platform administrator's work.
 */
public record Opened(String phoneKey, String token, List<ShopChoice> shops, boolean platform, UUID chosenMembershipId) {

    /** No secrets in a log. */
    @Override
    public String toString() {
        return "Opened[shops=" + shops.size() + "]";
    }
}
