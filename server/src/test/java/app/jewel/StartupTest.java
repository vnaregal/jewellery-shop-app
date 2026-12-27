package app.jewel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestSettings;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

class StartupTest {

    private final TimeZone before = TimeZone.getDefault();

    @AfterEach
    void restoreZone() {
        TimeZone.setDefault(before);
    }

    private static ConfigurableApplicationContext start(Map<String, String> changes) {
        TestDb.get(); // the container
        return Application.start(TestSettings.args(changes));
    }

    @Test
    void startsAsAppLoginInUtc() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Calcutta"));
        try (var context = start(Map.of())) {
            assertThat(context.isRunning()).isTrue();
            assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
        }
    }

    @Test
    void refusesOwnerLogin() {
        assertThatThrownBy(() -> start(Map.of("spring.datasource.username", "jewel_owner",
                "spring.datasource.password", "owner")).close())
                .hasStackTraceContaining("must not own tables");
    }
}
