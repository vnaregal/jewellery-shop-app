package app.jewel.signin;

import app.jewel.shared.access.Role;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** The signed-in person as the app shows them. Role and shop are null until one is chosen. */
public record Me(String name, Role role, Shop shop, Set<AllowedAction> allowedActions, LocalDate planEndsOn) {

    public record Shop(UUID id, String name) {
    }
}
