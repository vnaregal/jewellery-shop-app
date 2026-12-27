package app.jewel.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import testkit.HttpBeans;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the real server on a random port against the test database, with a clock the test controls. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(HttpBeans.class)
public abstract class HttpTest {

    protected static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    protected int port;
    @Autowired
    protected TestClock clock;
    @Autowired
    protected RecordingSmsSender sms;
    protected final Fixtures fx = new Fixtures();
    protected final JdbcClient db = JdbcClient.create(TestDb.get().owner());

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        TestSettings.all().forEach((k, v) -> registry.add(k, () -> v));
    }

    /** All HTTP tests share one server and its data. A day later, no limit from an earlier test counts any more. */
    @BeforeEach
    void nextDay() {
        clock.advance(Duration.ofHours(25));
    }

    protected static String newMobile() {
        return "+919" + "%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** From a new installation, so that only the limits of the number and the address apply. */
    protected Response askOtp(String mobile) {
        return call("POST", "/api/v1/auth/otp/request", null,
                Map.of("mobile", mobile, "installId", UUID.randomUUID().toString()));
    }

    protected Response verifyOtp(String requestId, String otp) {
        return call("POST", "/api/v1/auth/otp/verify", null, Map.of("requestId", requestId, "otp", otp));
    }

    /** Asks for an OTP and enters it. The number must be registered. */
    protected String setupToken(String mobile) {
        Response asked = askOtp(mobile);
        assertThat(asked.status()).as(asked.body()).isEqualTo(200);
        Response r = verifyOtp(asked.json().path("requestId").asString(""), sms.nextOtp(mobile));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json().path("setupToken").asString("");
    }

    /** Runs the same call n times at the same moment. */
    protected static <T> List<T> atOnce(int n, Callable<T> work) {
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            List<Future<T>> running = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                running.add(pool.submit(() -> {
                    go.await();
                    return work.call();
                }));
            }
            go.countDown();
            List<T> out = new ArrayList<>();
            for (Future<T> f : running) {
                out.add(f.get(30, TimeUnit.SECONDS));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public record Response(int status, String body, java.net.http.HttpHeaders headers) {
        public JsonNode json() {
            return JSON.readTree(body);
        }

        public String code() {
            return json().path("code").asString("");
        }

        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    protected Response call(String method, String path, String token, Object body) {
        return send(method, path, token, body == null ? null : JSON.writeValueAsString(body), Map.of());
    }

    protected Response send(String method, String path, String token, String body, Map<String, String> headers) {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            r.header("Content-Type", "application/json");
        }
        if (token != null) {
            r.header("Authorization", "Bearer " + token);
        }
        headers.forEach(r::header);
        try {
            HttpResponse<String> a = HTTP.send(r.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(a.statusCode(), a.body(), a.headers());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
