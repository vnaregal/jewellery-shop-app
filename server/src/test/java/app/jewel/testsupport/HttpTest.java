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

    /** What the app keeps after a sign-in. */
    public record Phone(String phoneKey, String token) {
    }

    protected Response firstPin(String setupToken, String pin) {
        return call("POST", "/api/v1/auth/pin", null,
                Map.of("setupToken", setupToken, "pin", pin, "platform", "ANDROID", "model", "Test phone"));
    }

    /** A complete first sign-in on a new phone. */
    protected Phone signIn(String mobile, String pin) {
        Response r = firstPin(setupToken(mobile), pin);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return new Phone(r.json().path("phoneKey").asString(""), r.json().path("token").asString(""));
    }

    /** Opening the app on a phone that already has a PIN. */
    protected Response enterPin(String phoneKey, String pin) {
        return call("POST", "/api/v1/auth/pin/verify", null, Map.of("phoneKey", phoneKey, "pin", pin));
    }

    /** A new person with this role in a new shop. */
    protected String newMember(String role) {
        String mobile = newMobile();
        fx.memberFor(fx.tenant(), fx.user(mobile), role);
        return mobile;
    }

    protected String newAdministrator() {
        String mobile = newMobile();
        db.sql("update app_user set is_platform_admin = true where id = :id").param("id", fx.user(mobile)).update();
        return mobile;
    }

    protected static void refused(Response r, int status, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
        assertThat(r.code()).isEqualTo(code);
    }

    public record Member(UUID id, String mobile, String token) {
    }

    /** {@code owner} is the owner's token. */
    public record Shop(UUID id, UUID ownerId, String ownerMobile, String owner) {
    }

    protected Shop newShop() {
        UUID shop = fx.shop();
        UUID owner = fx.owner(shop);
        return new Shop(shop, owner, mobileOf(owner), tokenOf(owner));
    }

    protected Member addMember(UUID shop, String role) {
        UUID id = fx.member(shop, role);
        return new Member(id, mobileOf(id), tokenOf(id));
    }

    protected String mobileOf(UUID membership) {
        return db.sql("select mobile from app_user u join membership m on m.app_user_id = u.id where m.id = :m")
                .param("m", membership).query(String.class).single();
    }

    /** A session in this shop on a new phone, without the slow sign-in. It lasts 15 minutes of the test's clock. */
    protected String tokenOf(UUID membership) {
        return newSession("select app_user_id, tenant_id, id, false from membership where id = :id", membership);
    }

    /** A session of a new platform administrator. */
    protected String administrator() {
        return newSession("select id, cast(null as uuid), cast(null as uuid), true from app_user where id = :id",
                db.sql("select id from app_user where mobile = :m").param("m", newAdministrator()).query(UUID.class).single());
    }

    private String newSession(String who, UUID id) {
        String token = "test-" + UUID.randomUUID() + UUID.randomUUID();
        var now = clock.instant().atOffset(java.time.ZoneOffset.UTC);
        db.sql("with who (app_user_id, tenant_id, membership_id, admin) as (" + who + "), d as ("
                + "insert into device (app_user_id, phone_key_hash, pin_hash, platform, otp_verified_at, last_used_at) "
                + "select app_user_id, sha256(cast(:t || 'phone' as bytea)), 'none', 'ANDROID', :now, :now from who returning id) "
                + "insert into session (token_hash, device_id, tenant_id, membership_id, as_platform_admin, created_at, "
                + "token_issued_at, last_seen_at) "
                + "select sha256(cast(:t as bytea)), d.id, tenant_id, membership_id, admin, :now, :now, :now from who, d")
                .param("id", id).param("t", token).param("now", now).update();
        return token;
    }

    /** The body of a change. {@code fields} are name and value in turn; a value may be null. */
    protected static Map<String, Object> body(int version, Object... fields) {
        Map<String, Object> out = fields(fields);
        out.put("version", version);
        return out;
    }

    protected static Map<String, Object> fields(Object... fields) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            out.put((String) fields[i], fields[i + 1]);
        }
        return out;
    }

    public record Audited(String action, String entity, UUID entityId, UUID byMember, JsonNode before, JsonNode after,
            String reason, String requestId) {
    }

    /** The shop's audit rows, oldest first. */
    protected List<Audited> audit(UUID shop) {
        return db.sql("select *, coalesce(old_value, '{}')::text as o, coalesce(new_value, '{}')::text as n "
                + "from audit_log where tenant_id = :t order by id").param("t", shop)
                .query((r, n) -> new Audited(r.getString("action"), r.getString("entity"),
                        r.getObject("entity_id", UUID.class), r.getObject("by_member", UUID.class),
                        JSON.readTree(r.getString("o")), JSON.readTree(r.getString("n")), r.getString("reason"),
                        r.getString("request_id"))).list();
    }

    protected Response me(String token) {
        return call("GET", "/api/v1/me", token, null);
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

    /** A save that must happen only once. */
    protected Response save(String path, String token, UUID key, Object body) {
        return send("POST", path, token, JSON.writeValueAsString(body), Map.of("Idempotency-Key", key.toString()));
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
            Response answer = new Response(a.statusCode(), a.body(), a.headers());
            Contract.get().check(method, path, answer);
            return answer;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
