package app.jewel.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.access.Open;
import app.jewel.testsupport.Contract;
import app.jewel.testsupport.HttpTest;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** HttpTest also checks every answer in every test against the file. */
class ContractTest extends HttpTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    private Set<String> served(boolean openOnly) {
        Set<String> out = new TreeSet<>();
        mapping.getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType().getPackageName().startsWith("app.jewel")
                    && (!openOnly || method.hasMethodAnnotation(Open.class))) {
                info.getMethodsCondition().getMethods().forEach(m ->
                        info.getPatternValues().forEach(p -> out.add(m + " " + p)));
            }
        });
        return out;
    }

    @Test
    void pathsAndMethodsMatch() {
        assertThat(Contract.get().calls(false)).isNotEmpty().isEqualTo(served(false));
    }

    @Test
    void openPathsMatch() {
        assertThat(Contract.get().calls(true)).isNotEmpty().isEqualTo(served(true));
    }

    @Test
    void anAnswerOutsideTheFileIsCaught() {
        Response good = call("GET", "/api/v1/app-info", null, null);
        for (Response bad : new Response[] {
                new Response(200, "{\"minVersion\":\"1\",\"extra\":1}", good.headers()),
                new Response(200, "{}", good.headers()),
                new Response(418, good.body(), good.headers())}) {
            assertThatThrownBy(() -> Contract.get().check("GET", "/api/v1/app-info", bad)).isInstanceOf(AssertionError.class);
        }
    }

    @Test
    void pathParametersAreChecked() {
        Contract things = Contract.of(JSON.readTree("""
                {"paths":{"/things/{id}":{"get":{"responses":{"200":{"content":{"application/json":{
                  "schema":{"type":"object","required":["id"]}}}}}}},
                  "/things/last":{"get":{"responses":{"204":{}}}}}}
                """));
        var headers = call("GET", "/api/v1/app-info", null, null).headers();
        String path = "/api/v1/things/0b7c1e52-6a1f-4d0e-9a55-3f0f2f6f1a01?limit=1";
        things.check("GET", path, new Response(200, "{\"id\":1}", headers));
        things.check("GET", "/api/v1/things/last", new Response(204, "", headers));
        assertThatThrownBy(() -> things.check("GET", path, new Response(200, "{}", headers)))
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> things.check("GET", path, new Response(404, "{}", headers)))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void examplesMatchTheirSchemas() {
        assertThat(Contract.get().checkExamples()).isGreaterThan(20);
    }
}
