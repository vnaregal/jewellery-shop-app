package app.jewel.signin;

import app.jewel.shared.access.Role;
import java.util.UUID;

/**
 * Who is making this request. {@code role} is null until a shop or the platform is chosen. {@code tenantId} and
 * {@code membershipId} are null then, and also for the platform administrator.
 */
public record Principal(UUID sessionId, UUID deviceId, UUID userId, UUID tenantId, UUID membershipId, Role role) {
}
