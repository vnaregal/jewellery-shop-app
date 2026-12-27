package app.jewel.signin;

import java.util.UUID;

/** The same for every number, registered or not. */
public record OtpRequested(UUID requestId, int retryAfterSeconds) {
}
