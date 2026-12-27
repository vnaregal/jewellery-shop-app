package app.jewel.web;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

/** Every path is closed unless it is listed here. Tokens travel in a header, so there is no cookie to protect. */
@Configuration(proxyBeanMethods = false)
class SecurityConfig implements WebMvcConfigurer {

    /** Method and path of each call that needs no token. A test keeps this equal to the {@code @Open} methods. */
    static final List<String> OPEN_CALLS = List.of(
            "GET /api/v1/app-info",
            "POST /api/v1/auth/otp/request",
            "POST /api/v1/auth/otp/verify");

    @Bean
    SecurityFilterChain access(HttpSecurity http, JsonMapper json) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> {
                    a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    a.requestMatchers(HttpMethod.GET, "/health/live", "/health/ready").permitAll();
                    for (String call : OPEN_CALLS) {
                        String[] parts = call.split(" ");
                        a.requestMatchers(HttpMethod.valueOf(parts[0]), parts[1]).permitAll();
                    }
                    a.anyRequest().authenticated();
                })
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, x) ->
                                Problem.of(401, "SESSION_ENDED").write(response, json))
                        .accessDeniedHandler((request, response, x) ->
                                Problem.of(403, "NOT_ALLOWED").write(response, json)))
                .build();
    }

    /** Addresses the firewall refuses, such as one with a double slash. */
    @Bean
    RequestRejectedHandler unusableAddress(JsonMapper json) {
        return (request, response, x) -> Problem.of(400, "FIELD_INVALID").write(response, json);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AccessInterceptor()).excludePathPatterns("/error");
    }
}
