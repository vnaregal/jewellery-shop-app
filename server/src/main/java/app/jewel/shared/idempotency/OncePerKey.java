package app.jewel.shared.idempotency;

import app.jewel.shared.input.RequestKey;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs a save once for each key, and gives the first answer to every repeat. */
@Component
public class OncePerKey {

    private static final int CREATED = 201;

    private final RequestKeys keys = new RequestKeys();
    private final JsonMapper json;

    public OncePerKey(JsonMapper json) {
        this.json = json;
    }

    /** Call it inside the transaction of the work. Returns the answer as JSON. */
    public String run(JdbcClient tx, UUID tenantId, UUID memberId, String keyHeader, String route, JsonNode body,
            Supplier<Object> work) {
        UUID key = RequestKey.parse(keyHeader);
        if (keys.begin(tx, tenantId, memberId, key, route, hash(body)) instanceof Replay first) {
            return first.responseJson();
        }
        String answer = json.writeValueAsString(work.get());
        keys.complete(tx, tenantId, memberId, key, CREATED, answer);
        return answer;
    }

    public static byte[] hash(JsonNode body) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
