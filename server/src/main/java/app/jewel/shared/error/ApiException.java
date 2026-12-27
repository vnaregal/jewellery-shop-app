package app.jewel.shared.error;

import java.util.Map;

/** A refusal the app can explain: an error code from LLD 8.10 and the values its message needs. */
public final class ApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final transient Map<String, Object> params;
    private final transient Map<String, String> fields;

    public ApiException(int status, String code) {
        this(status, code, Map.of());
    }

    public ApiException(int status, String code, Map<String, Object> params) {
        this(status, code, params, Map.of());
    }

    private ApiException(int status, String code, Map<String, Object> params, Map<String, String> fields) {
        super(code);
        this.status = status;
        this.code = code;
        this.params = Map.copyOf(params);
        this.fields = Map.copyOf(fields);
    }

    /** One field of the request cannot be used. */
    public static ApiException invalidField(String field) {
        return new ApiException(400, "FIELD_INVALID", Map.of(), Map.of(field, "INVALID"));
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> params() {
        return params;
    }

    public Map<String, String> fields() {
        return fields;
    }
}
