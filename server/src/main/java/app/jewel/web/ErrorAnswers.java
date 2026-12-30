package app.jewel.web;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.KeyReusedException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;

/** Turns every exception from a controller into the error form of LLD 8.1. */
@RestControllerAdvice
class ErrorAnswers {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorAnswers.class);
    /** PostgreSQL: lock_timeout ran out. */
    private static final String WAITED_TOO_LONG = "55P03";

    @ExceptionHandler
    ResponseEntity<Problem> refused(ApiException e) {
        return Problem.of(e.status(), e.code(), e.params(), e.fields()).answer();
    }

    @ExceptionHandler
    ResponseEntity<Problem> keyReused(KeyReusedException e) {
        return Problem.of(409, "KEY_REUSED").answer();
    }

    @ExceptionHandler
    ResponseEntity<Problem> invalid(MethodArgumentNotValidException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors().forEach(f ->
                fields.put(f.getField(), f.getRejectedValue() == null ? "REQUIRED" : "INVALID"));
        return Problem.of(400, "FIELD_INVALID", Map.of(), fields).answer();
    }

    @ExceptionHandler
    ResponseEntity<Problem> unreadable(HttpMessageNotReadableException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (e.getCause() instanceof JacksonException cause && !cause.getPath().isEmpty()) {
            String field = cause.getPath().getFirst().getPropertyName();
            if (field != null) {
                fields.put(field, "INVALID");
            }
        }
        return Problem.of(400, "FIELD_INVALID", Map.of(), fields).answer();
    }

    /** An ID or number in the address that is not one. */
    @ExceptionHandler
    ResponseEntity<Problem> badAddress(MethodArgumentTypeMismatchException e) {
        return Problem.of(400, "FIELD_INVALID", Map.of(), Map.of(e.getName(), "INVALID")).answer();
    }

    @ExceptionHandler
    ResponseEntity<Problem> other(Exception e) {
        // Spring's own refusals: unknown path, wrong method, wrong content type.
        if (e instanceof ErrorResponse refusal && refusal.getStatusCode().is4xxClientError()) {
            int status = refusal.getStatusCode().value();
            return Problem.of(status, status == 404 ? "NOT_FOUND" : "FIELD_INVALID").answer();
        }
        return unhandled(e).answer();
    }

    /**
     * For an error that nothing else handled. Somebody who waited too long for others gets BUSY: the transaction was
     * rolled back, so the same request can be sent again. A try of a PIN or OTP is saved before that, and stays counted.
     */
    static Problem unhandled(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && WAITED_TOO_LONG.equals(sql.getSQLState())) {
                LOG.warn("Waited too long for a lock: {}", e.getMessage());
                return Problem.of(503, "BUSY");
            }
        }
        LOG.error("Unexpected error", e);
        return Problem.of(500, "UNEXPECTED");
    }
}
