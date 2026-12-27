package app.jewel.web;

import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import app.jewel.signin.SignIn;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Turns the session token into the person making the request. An open call never looks at the token, except {@code eitherWay}:
 * that one works without a session, and with one does something else. The calls in {@code leaving} also work in a blocked shop. */
class TokenFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final SignIn signIn;
    private final SessionRateLimit limit;
    private final RequestMatcher open;
    private final RequestMatcher eitherWay;
    private final RequestMatcher leaving;
    private final JsonMapper json;

    TokenFilter(SignIn signIn, SessionRateLimit limit, RequestMatcher open, RequestMatcher eitherWay,
            RequestMatcher leaving, JsonMapper json) {
        this.signIn = signIn;
        this.limit = limit;
        this.open = open;
        this.eitherWay = eitherWay;
        this.leaving = leaving;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header == null || !header.startsWith(BEARER) 
                || open.matches(request) && !eitherWay.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            Principal person = who(request);
            if (person != null) {
                limit.count(person.sessionId());
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(new PreAuthenticatedAuthenticationToken(person, null, List.of()));
                SecurityContextHolder.setContext(context);
            }
        } catch (ApiException e) {
            Problem.of(e.status(), e.code(), e.params(), e.fields()).write(response, json);
            return;
        }
        chain.doFilter(request, response);
    }

    private Principal who(HttpServletRequest request) {
        try {
            return signIn.resolve(request.getHeader("Authorization").substring(BEARER.length()),
                    leaving.matches(request));
        } catch (ApiException e) {
            if (eitherWay.matches(request)) {
                return null; // an old token does not stop a first PIN
            }
            throw e;
        }
    }
}
