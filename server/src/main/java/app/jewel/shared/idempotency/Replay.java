package app.jewel.shared.idempotency;

/** The key was already used with the same details: return this stored answer and do nothing else. */
public record Replay(int httpStatus, String responseJson) implements Begin {
}
