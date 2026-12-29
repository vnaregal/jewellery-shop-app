package app.jewel.shared.idempotency;

import app.jewel.shared.input.RequestKey;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs a save once for each key, and gives the first answer to every repeat. */
@Component
public class OncePerKey {

    private final RequestKeys keys;
    private final JsonMapper json;

    public OncePerKey(JsonMapper json, Clock clock) {
        this.json = json;
        this.keys = new RequestKeys(clock);
    }

    /** Call it inside the transaction of the work. {@code status} is the status of an answer that is not an error. */
    public ResponseEntity<String> run(JdbcClient tx, UUID tenantId, UUID memberId, String keyHeader, String route, JsonNode body,
            int status, Supplier<Object> work) {
        UUID key = RequestKey.parse(keyHeader);
        if (keys.begin(tx, tenantId, memberId, key, route, hash(body)) instanceof Replay first) {
            return answer(first.httpStatus(), first.responseJson());
        }
        String answer = json.writeValueAsString(work.get());
        keys.complete(tx, tenantId, memberId, key, status, answer);
        return answer(status, answer);
    }

    private static ResponseEntity<String> answer(int status, String json) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(json);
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
