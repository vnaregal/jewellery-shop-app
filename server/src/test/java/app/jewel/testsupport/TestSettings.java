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
        for (String set : new String[] {"otp", "pin"}) {
            s.put("jewel.keys." + set + ".current", "1");
            s.put("jewel.keys." + set + ".values.1", "dGVzdCBvbmx5IGtleSwgbmV2ZXIgdXNlZCBhbnl3aGVyZSBlbHNl");
        }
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
