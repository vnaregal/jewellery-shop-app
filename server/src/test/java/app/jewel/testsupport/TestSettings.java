package app.jewel.testsupport;

import java.util.LinkedHashMap;
import java.util.Map;

/** Settings that let the server start against the test container. */
public final class TestSettings {

    private TestSettings() {
    }

    public static Map<String, String> all() {
        Map<String, String> s = new LinkedHashMap<>();
        s.put("server.port", "0");
        s.put("spring.datasource.url", TestDb.get().jdbcUrl());
        s.put("spring.datasource.username", "jewel_app");
        s.put("spring.datasource.password", "app");
        s.put("spring.flyway.user", "jewel_owner");
        s.put("spring.flyway.password", "owner");
        return s;
    }

    /** Command line form, with changes; an empty value removes the setting. */
    public static String[] args(Map<String, String> changes) {
        Map<String, String> s = all();
        changes.forEach((k, v) -> {
            if (v.isEmpty()) {
                s.remove(k);
            } else {
                s.put(k, v);
            }
        });
        return s.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }
}
