package app.jewel.shared.config;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Stops the server when a password or key from {@code application-dev.yaml}, which is public, is used for real. */
@Component
class DevSecretsCheck {

    /** How every development password, and every development key in base64, begins. */
    private static final List<String> MARKS = List.of("dev-only", "REVWIE9OTFkg");

    DevSecretsCheck(Environment env) {
        if (env.acceptsProfiles(Profiles.of("dev"))) {
            return;
        }
        Map<String, String> secrets = new TreeMap<>();
        for (String password : List.of("spring.datasource.password", "spring.flyway.password")) {
            secrets.put(password, env.getProperty(password, ""));
        }
        for (String keys : List.of("jewel.keys.otp.values", "jewel.keys.pin.values")) {
            Binder.get(env).bind(keys, Bindable.mapOf(String.class, String.class))
                    .ifBound(values -> values.forEach((number, key) -> secrets.put(keys + "." + number, key)));
        }
        secrets.forEach((setting, value) -> {
            if (MARKS.stream().anyMatch(value::startsWith)) {
                throw new IllegalStateException(setting + " is a development secret. It works in the dev profile only.");
            }
        });
    }
}
