package app.jewel.shared.idempotency;

/** The same request key arrived with different details (API error code KEY_REUSED). */
public final class KeyReusedException extends RuntimeException {

    public KeyReusedException() {
        super("KEY_REUSED");
    }

    public String code() {
        return "KEY_REUSED";
    }
}
