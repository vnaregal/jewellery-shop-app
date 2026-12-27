package app.jewel.web;

import app.jewel.shared.access.Open;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.SignedIn;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Applies the access rule written on the controller method. A method without a rule is refused. */
class AccessInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method && !allowed(method)) {
            throw new ApiException(403, "NOT_ALLOWED");
        }
        return true;
    }

    private static boolean allowed(HandlerMethod method) {
        if (method.hasMethodAnnotation(Open.class)) {
            return true;
        }
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        if (who == null || !(who.getPrincipal() instanceof Principal person)) {
            return false;
        }
        RequiresRole rule = method.getMethodAnnotation(RequiresRole.class);
        return rule == null
                ? method.hasMethodAnnotation(SignedIn.class)
                : person.role() != null && Arrays.asList(rule.value()).contains(person.role());
    }
}
