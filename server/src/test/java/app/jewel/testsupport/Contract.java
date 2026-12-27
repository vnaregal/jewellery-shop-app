package app.jewel.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The OpenAPI file, and the check of real answers against it. */
public final class Contract {

    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");
    private static final Contract INSTANCE = new Contract(file());

    private final JsonNode doc;

    private Contract(JsonNode doc) {
        this.doc = doc;
    }

    public static Contract of(JsonNode doc) {
        return new Contract(doc);
    }

    private static JsonNode file() {
        try {
            return new YAMLMapper().readTree(Files.readString(Path.of("api/openapi.yaml")));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static Contract get() {
        return INSTANCE;
    }

    /** Every {@code METHOD /path}, or only those that need no token. */
    public Set<String> calls(boolean openOnly) {
        Set<String> out = new TreeSet<>();
        doc.path("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            boolean open = op.getValue().path("security").isArray() && op.getValue().path("security").isEmpty();
            if (METHODS.contains(op.getKey()) && (open || !openOnly)) {
                out.add(op.getKey().toUpperCase(Locale.ROOT) + " /api/v1" + path.getKey());
            }
        }));
        return out;
    }

    /** Fails when a documented call gives an answer the file does not describe. */
    public void check(String method, String path, HttpTest.Response r) {
        String call = documented(method + " " + path.replaceAll("\\?.*", ""));
        if (call == null) {
            return; // a test-only call or an unknown path; ContractTest compares the paths themselves
        }
        JsonNode operation = doc.path("paths").path(call.substring(call.indexOf("/api/v1") + "/api/v1".length()))
                .path(method.toLowerCase(Locale.ROOT));
        JsonNode response = follow(operation.path("responses").path(String.valueOf(r.status())));
        assertThat(response.isMissingNode()).as("%s: status %s is not in openapi.yaml: %s", call, r.status(), r.body())
                .isFalse();
        JsonNode content = response.path("content");
        if (content.isMissingNode()) {
            assertThat(r.body()).as(call + " has no body").isEmpty();
            return;
        }
        String type = r.header("Content-Type").replaceAll(";.*", "");
        assertThat(content.has(type)).as("%s: content type %s", call, type).isTrue();
        assertMatches(call + " " + r.status(), content.path(type).path("schema"), r.json());
    }

    /** The call as the file writes it, with names such as {id} for the parts that differ. */
    private String documented(String call) {
        Set<String> all = calls(false);
        return all.contains(call) ? call : all.stream()
                .filter(c -> call.matches(c.replaceAll("\\{[a-zA-Z]+}", "[^/]+"))).findFirst().orElse(null);
    }

    /** Every example in the file, against the schema beside it. */
    public int checkExamples() {
        int[] checked = {0};
        calls(false).forEach(call -> {
            String[] p = call.split(" /api/v1");
            JsonNode op = doc.path("paths").path(p[1]).path(p[0].toLowerCase(Locale.ROOT));
            if (op.has("requestBody")) {
                checked[0] += examples(call + " request", op.path("requestBody").path("content"));
            }
            op.path("responses").properties().forEach(r -> {
                JsonNode content = follow(r.getValue()).path("content");
                if (!content.isMissingNode()) {
                    checked[0] += examples(call + " " + r.getKey(), content);
                }
            });
        });
        return checked[0];
    }

    private int examples(String where, JsonNode content) {
        int n = 0;
        for (var type : content.properties()) {
            JsonNode schema = type.getValue().path("schema");
            if (type.getValue().has("example")) {
                assertMatches(where, schema, type.getValue().path("example"));
                n++;
            }
            for (var e : type.getValue().path("examples").properties()) {
                assertMatches(where + " " + e.getKey(), schema, e.getValue().path("value"));
                n++;
            }
        }
        assertThat(n).as(where + " has an example").isPositive();
        return n;
    }

    private JsonNode follow(JsonNode node) {
        return node.has("$ref") ? doc.at(node.path("$ref").asString("").substring(1)) : node;
    }

    private void assertMatches(String where, JsonNode schema, JsonNode value) {
        ObjectNode whole = HttpTest.JSON.createObjectNode();
        whole.setAll((ObjectNode) schema);
        whole.set("components", doc.path("components")); // so that its references resolve
        assertThat(SCHEMAS.getSchema(whole).validate(value)).as(where + ": " + value).isEmpty();
    }
}
