package app.jewel.shared.idempotency;

/** Outcome of starting a request that carries a request key (LLD 5.2). */
public sealed interface Begin permits Fresh, Replay {
}
