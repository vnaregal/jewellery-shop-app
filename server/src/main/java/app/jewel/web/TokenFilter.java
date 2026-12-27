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

/** Turns the session token into the person making the request. An open call never looks at the token. */
class TokenFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final SignIn signIn;
    private final SessionRateLimit limit;
    private final RequestMatcher open;
    private final JsonMapper json;

    TokenFilter(SignIn signIn, SessionRateLimit limit, RequestMatcher open, JsonMapper json) {
        this.signIn = signIn;
        this.limit = limit;
        this.open = open;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header == null || !header.startsWith(BEARER) || open.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            Principal person = signIn.resolve(request.getHeader("Authorization").substring(BEARER.length()));
            limit.count(person.sessionId());
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new PreAuthenticatedAuthenticationToken(person, null, List.of()));
            SecurityContextHolder.setContext(context);
        } catch (ApiException e) {
            Problem.of(e.status(), e.code(), e.params(), e.fields()).write(response, json);
            return;
        }
        chain.doFilter(request, response);
    }
}
