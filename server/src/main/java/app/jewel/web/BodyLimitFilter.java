package app.jewel.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refuses a large body before anything reads it. Tomcat limits forms only, so without this a few huge JSON bodies from
 * callers without an account could use up the server's memory. A later file upload needs its own, larger limit.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class BodyLimitFilter extends OncePerRequestFilter {

    private static final int USUAL = 16 * 1024;
    /** 30 ornaments with Kannada notes and lists of stones. */
    private static final int ORDER = 256 * 1024;

    private final JsonMapper json;

    BodyLimitFilter(JsonMapper json) {
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        int most = path.startsWith("/api/v1/orders") || path.startsWith("/api/v1/calculations/") ? ORDER : USUAL;
        if (request.getContentLengthLong() > most) {
            Problem.of(413, "FIELD_INVALID").write(response, json);
            return;
        }
        if (request.getContentLengthLong() >= 0) {
            chain.doFilter(request, response); // Tomcat reads no more than the stated length
            return;
        }
        // Length not stated: there may be no body at all, or one without an end.
        byte[] body = request.getInputStream().readNBytes(most + 1);
        if (body.length > most) {
            Problem.of(413, "FIELD_INVALID").write(response, json);
            return;
        }
        chain.doFilter(new ReadAlready(request, body), response);
    }

    private static final class ReadAlready extends HttpServletRequestWrapper {

        private final ByteArrayInputStream body;

        ReadAlready(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    return body.read();
                }

                @Override
                public boolean isFinished() {
                    return body.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
