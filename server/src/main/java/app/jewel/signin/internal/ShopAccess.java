package app.jewel.signin.internal;

import app.jewel.shared.access.Role;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One person's place in one shop, as it is now. {@code planEndsOn} and {@code signedOutAt} may be null. */
public record ShopAccess(UUID membershipId, UUID tenantId, String shopName, String name, Role role, boolean active,
        boolean blocked, boolean demo, Instant signedOutAt, LocalDate planEndsOn) {

    /** False after the owner signed this person out, until they prove their number again on this phone. */
    public boolean openTo(Instant otpAt) {
        return active && (signedOutAt == null || signedOutAt.isBefore(otpAt));
    }

    public boolean usable() {
        return active && !blocked;
    }
}
