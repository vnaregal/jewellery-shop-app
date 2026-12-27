package app.jewel.shared.idempotency;

/** First time this key is seen: do the work, then call {@code RequestKeys.complete} in the same transaction. */
public record Fresh() implements Begin {
}
