package app.jewel.signin;

import app.jewel.shared.access.Role;
import java.util.UUID;

/** A shop this person may choose. A blocked shop is shown but cannot be opened. */
public record ShopChoice(UUID membershipId, String shopName, Role role, boolean blocked) {
}
