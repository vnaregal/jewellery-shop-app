package testkit;

import app.jewel.testsupport.RecordingSmsSender;
import app.jewel.testsupport.TestClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** Test replacements. Outside app.jewel, or StartupTest's plain server start would find them in its scan. */
@TestConfiguration
@Import(ProbeConfig.class)
public class HttpBeans {

    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }

    @Bean
    RecordingSmsSender recordingSmsSender() {
        return new RecordingSmsSender();
    }
}
