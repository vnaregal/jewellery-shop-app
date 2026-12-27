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

    public static ApiException invalidFields(Map<String, String> fields) {
        return new ApiException(400, "FIELD_INVALID", Map.of(), fields);
    }

    /** Also the answer for a record of another shop, so that nobody learns it exists. */
    public static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND");
    }

    /** Someone else changed the record after this person read it. */
    public static ApiException versionChanged() {
        return new ApiException(409, "VERSION_CHANGED");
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
