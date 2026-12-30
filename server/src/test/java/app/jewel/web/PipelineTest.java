package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.access.Open;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.SignedIn;
import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class PipelineTest extends HttpTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void appInfoIsOpen() {
        Response r = send("GET", "/api/v1/app-info", null, null, Map.of("X-Request-Id", "from-the-caller"));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("minVersion").asString("")).isNotEmpty();
        assertThat(r.header("X-Request-Id")).isNotBlank().isNotEqualTo("from-the-caller");
    }

    @Test
    void closedByDefault() {
        Response r = call("GET", "/api/v1/nothing", null, null);
        assertProblem(r, 401, "SESSION_ENDED");
    }

    @Test
    void anUnusableAddressIsAlsoAnsweredAsAProblem() {
        assertProblem(call("GET", "/api/v1//app-info", null, null), 400, "FIELD_INVALID");
    }

    @Test
    void healthIsOpen() {
        for (String path : List.of("/health/live", "/health/ready")) {
            Response r = call("GET", path, null, null);
            assertThat(r.status()).as(path).isEqualTo(200);
            assertThat(r.json().path("status").asString("")).isEqualTo("UP");
            assertThat(r.body()).doesNotContainIgnoringCase("postgres").doesNotContain("components");
        }
        for (String path : List.of("/actuator/env", "/env", "/health", "/health/ready/db")) {
            assertThat(call("GET", path, null, null).status()).as(path).isEqualTo(401);
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "-", value = {
        "{\"mobile\":               | -",
        "{\"count\":1}              | mobile",
        "{\"mobile\":{},\"count\":1}  | mobile",
        "{\"mobile\":\"x\",\"count\":\"many\"} | count"})
    void badBodyIsFieldInvalid(String body, String field) {
        Response r = send("POST", "/test/body", null, body, Map.of());
        assertProblem(r, 400, "FIELD_INVALID");
        assertThat(r.json().path("fields").propertyNames())
                .containsExactlyElementsOf(field == null ? List.of() : List.of(field));
    }

    @Test
    void emptyBodyIsFieldInvalid() {
        assertProblem(call("POST", "/test/body", null, null), 400, "FIELD_INVALID");
    }

    @Test
    void unexpectedErrorHidesDetail() {
        Response r = call("GET", "/test/fail", null, null);
        assertProblem(r, 500, "UNEXPECTED");
        assertThat(r.body()).doesNotContain("secret");
    }

    /** Every call can wait for its session, before it reaches a controller. */
    @Test
    void aLongWaitForTheSessionIsBusy() {
        String owner = newShop().owner();
        clock.advance(Duration.ofMinutes(10)); // so that the session is marked as seen again
        Response r = new TransactionTemplate(new DataSourceTransactionManager(TestDb.get().owner())).execute(s -> {
            db.sql("select 1 from session for update").query().listOfRows();
            return me(owner);
        });
        assertProblem(r, 503, "BUSY");
        assertThat(me(owner).status()).isEqualTo(200);
    }

    @Test
    void aCallWithoutAnAccessRuleIsRefused() {
        assertProblem(call("GET", "/test/no-rule", null, null), 403, "NOT_ALLOWED");
    }

    @Test
    void unknownAndWrongMethodAreProblems() {
        assertProblem(call("GET", "/test/unknown", null, null), 404, "NOT_FOUND");
        assertProblem(call("GET", "/test/body", null, null), 405, "FIELD_INVALID");
    }

    @Test
    void everyEndpointHasAnAccessRule() {
        Set<String> open = new TreeSet<>();
        mapping.getHandlerMethods().forEach((info, method) -> {
            if (!method.getBeanType().getPackageName().startsWith("app.jewel")) {
                return;
            }
            long rules = Stream.of(Open.class, SignedIn.class, RequiresRole.class)
                    .filter(method::hasMethodAnnotation).count();
            assertThat(rules).as(method.toString()).isEqualTo(1);
            if (method.hasMethodAnnotation(Open.class)) {
                info.getMethodsCondition().getMethods().forEach(m ->
                        info.getPatternValues().forEach(p -> open.add(m + " " + p)));
            }
        });
        assertThat(open).isNotEmpty().isEqualTo(new TreeSet<>(SecurityConfig.OPEN_CALLS));
    }

    private static void assertProblem(Response r, int status, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(status);
        assertThat(r.header("Content-Type")).startsWith("application/problem+json");
        assertThat(r.code()).isEqualTo(code);
        assertThat(r.json().path("status").asInt()).isEqualTo(status);
        assertThat(r.json().path("params").isObject()).isTrue();
        assertThat(r.json().path("fields").isObject()).isTrue();
        assertThat(r.json().path("requestId").asString("")).isNotEmpty().isEqualTo(r.header("X-Request-Id"));
    }
}
