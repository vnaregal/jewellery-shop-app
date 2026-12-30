package app.jewel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestSettings;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

class StartupTest {

    private final TimeZone before = TimeZone.getDefault();

    @AfterEach
    void restoreZone() {
        TimeZone.setDefault(before);
    }

    private static ConfigurableApplicationContext start(Map<String, String> changes) {
        TestDb.get(); // the container
        Map<String, String> all = new HashMap<>(Map.of("spring.profiles.active", "dev")); // for its SMS sender
        all.putAll(changes);
        return Application.start(TestSettings.args(all));
    }

    @Test
    void startsAsAppLoginInUtc() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Calcutta"));
        try (var context = start(Map.of("jewel.platform-admin-mobile", "98000 00002"))) {
            assertThat(context.isRunning()).isTrue();
            assertThat(context.getEnvironment().getProperty("jewel.records.keep-years")).as("usual number of years").isEqualTo("8");
            assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
            assertThat(JdbcClient.create(TestDb.get().owner())
                    .sql("select count(*) from app_user where is_platform_admin").query(Integer.class).single())
                    .as("first administrator").isPositive();
        }
    }

    @Test
    void refusesOwnerLogin() {
        assertThatThrownBy(() -> start(Map.of("spring.datasource.username", "jewel_owner",
                "spring.datasource.password", "owner")).close())
                .hasStackTraceContaining("must not own tables");
    }

    @Test
    void refusesToStartWithoutSender() {
        assertThatThrownBy(() -> start(Map.of("spring.profiles.active", "")).close())
                .hasStackTraceContaining("No SMS sender");
    }

    @Test
    void refusesToStartWithoutKeys() {
        assertThatThrownBy(() -> start(Map.of("jewel.keys.pin.current", "9")).close())
                .hasStackTraceContaining("jewel.keys.pin");
    }

    /** A wrong value would destroy records too early, or keep them for ever. */
    @Test
    void refusesAWrongNumberOfYears() {
        for (String wrong : new String[] {"6", "31", "x"}) {
            assertThatThrownBy(() -> start(Map.of("jewel.records.keep-years", wrong)).close()).as(wrong)
                    .hasStackTraceContaining("jewel.records.keep-years");
        }
    }
}
