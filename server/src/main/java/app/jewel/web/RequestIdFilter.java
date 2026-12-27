package app.jewel.web;

import app.jewel.shared.request.RequestId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Gives each request its number, and is the last stop for an error that nothing inside handled. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestIdFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Request-Id";
    private static final Logger LOG = LoggerFactory.getLogger(RequestIdFilter.class);

    private final JsonMapper json;

    RequestIdFilter(JsonMapper json) {
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Always our own: a caller's number could forge log lines or repeat another request's.
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        MDC.put(RequestId.LOG_KEY, id);
        response.setHeader(HEADER, id);
        try {
            chain.doFilter(request, response);
        } catch (RuntimeException | ServletException e) {
            LOG.error("Unexpected error", e);
            if (response.isCommitted()) {
                throw e;
            }
            response.resetBuffer();
            Problem.of(500, "UNEXPECTED").write(response, json);
        } finally {
            MDC.remove(RequestId.LOG_KEY);
        }
    }
}
