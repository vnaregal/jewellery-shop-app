package app.jewel.web;

import app.jewel.shared.access.Open;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.SignedIn;
import app.jewel.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Applies the access rule written on the controller method. A method without a rule is refused. */
class AccessInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method
                && !method.hasMethodAnnotation(Open.class)
                && !method.hasMethodAnnotation(SignedIn.class)
                && !method.hasMethodAnnotation(RequiresRole.class)) {
            throw new ApiException(403, "NOT_ALLOWED");
        }
        return true;
    }
}
