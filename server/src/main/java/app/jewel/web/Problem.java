package app.jewel.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

/** The one form of every error (LLD 8.1). */
record Problem(String code, int status, Map<String, Object> params, Map<String, String> fields, String requestId) {

    static Problem of(int status, String code) {
        return of(status, code, Map.of(), Map.of());
    }

    static Problem of(int status, String code, Map<String, Object> params, Map<String, String> fields) {
        return new Problem(code, status, params, fields, MDC.get(RequestIdFilter.LOG_KEY));
    }

    ResponseEntity<Problem> answer() {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(this);
    }

    /** For filters, which run outside Spring MVC. */
    void write(HttpServletResponse response, JsonMapper json) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(json.writeValueAsBytes(this));
    }
}
