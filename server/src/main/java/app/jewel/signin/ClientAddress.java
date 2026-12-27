package app.jewel.signin;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The internet address a request came from. */
@Component
class ClientAddress {

    private final boolean behindLoadBalancer;

    ClientAddress(@Value("${jewel.behind-load-balancer}") boolean behindLoadBalancer) {
        this.behindLoadBalancer = behindLoadBalancer;
    }

    InetAddress of(HttpServletRequest request) {
        String header = behindLoadBalancer ? request.getHeader("X-Forwarded-For") : null;
        if (header != null) {
            // The load balancer adds the address it saw at the end. Everything before that is the caller's word.
            try {
                return InetAddress.ofLiteral(header.substring(header.lastIndexOf(',') + 1).trim());
            } catch (IllegalArgumentException e) {
                // not an address: use the connection's
            }
        }
        return InetAddress.ofLiteral(request.getRemoteAddr());
    }
}
