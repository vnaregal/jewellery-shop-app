package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LogPrivacyTest extends HttpTest {

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final Logger ours = (Logger) LoggerFactory.getLogger("app.jewel");
    private final AppenderBase<ILoggingEvent> capture = new AppenderBase<>() {
        @Override
        protected void append(ILoggingEvent e) {
            lines.add(e.getFormattedMessage() + e.getMDCPropertyMap()
                    + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy())));
        }
    };

    @BeforeEach
    void startCapture() {
        capture.setContext(root.getLoggerContext());
        capture.start();
        root.addAppender(capture);
        ours.setLevel(Level.DEBUG);
    }

    @AfterEach
    void stopCapture() {
        root.detachAppender(capture);
        ours.setLevel(null);
    }

    @Test
    void nothingReadableIsLogged() throws Exception {
        String mobile = newMember("OWNER");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("mobile number", mobile.substring(3)); // also found inside the +91 form

        sms.failNext(); // its exception repeats the number and the code
        askOtp(mobile);
        clock.advance(Duration.ofSeconds(30));
        Response asked = askOtp(mobile);
        String otp = sms.nextOtp(mobile);
        secrets.put("OTP", otp);
        String id = asked.json().path("requestId").asString("");
        verifyOtp(id, otp.equals("000000") ? "000001" : "000000");
        String setup = verifyOtp(id, otp).json().path("setupToken").asString("");
        secrets.put("setup token", setup);
        Response opened = firstPin(setup, "2580");
        secrets.put("phone key", opened.json().path("phoneKey").asString(""));
        secrets.put("session token", opened.json().path("token").asString(""));
        me(opened.json().path("token").asString(""));
        enterPin(opened.json().path("phoneKey").asString(""), "7391");
        send("POST", "/api/v1/auth/otp/request", null, "{\"mobile\":\"" + mobile + "\", broken", Map.of());
        send("POST", "/api/v1/auth/pin/verify", null, "{\"phoneKey\":{\"x\":\"" + mobile + "\"},\"pin\":\"2580\"}", Map.of());
        call("GET", "/test/fail", null, null); // proves that the capture works
        Thread.sleep(300); // the SMS thread

        assertThat(lines).anyMatch(l -> l.contains("secret")).anyMatch(l -> l.startsWith("SMS for request"));
        secrets.forEach((name, value) -> {
            assertThat(value).as(name).isNotEmpty();
            assertThat(lines).as(name).noneMatch(l -> l.contains(value));
        });
        // Four digits turn up by chance in numbers and ids, so a PIN is looked for on its own.
        assertThat(lines).as("PIN").noneMatch(l -> l.matches("(?s).*(?<![0-9A-Za-z-])(2580|7391)(?![0-9A-Za-z-]).*"));
    }
}
