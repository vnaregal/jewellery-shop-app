package testkit;

import app.jewel.shared.access.Open;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Test-only calls under /test. Outside app.jewel so that the server's own scan never finds them. */
@TestConfiguration
public class ProbeConfig {

    @Bean
    @Order(0)
    SecurityFilterChain probeAccess(HttpSecurity http) throws Exception {
        return http.securityMatcher("/test/**").csrf(c -> c.disable())
                .authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }

    public record Body(@NotNull String mobile, @NotNull Integer count) {
    }

    // Registered by being nested in the imported configuration.
    @RestController
    static class Probe {

        /** Goes through the server's own access rules, unlike /test. */
        @RequiresRole(Role.OWNER)
        @GetMapping("/api/v1/probe/owner")
        String owner() {
            return "owner only";
        }

        @Open
        @PostMapping("/test/body")
        Map<String, Object> body(@Valid @RequestBody Body body) {
            return Map.of("mobile", body.mobile());
        }

        @Open
        @GetMapping("/test/fail")
        void fail() {
            throw new RuntimeException("secret");
        }

        @GetMapping("/test/no-rule")
        String noRule() {
            return "reached";
        }
    }
}
