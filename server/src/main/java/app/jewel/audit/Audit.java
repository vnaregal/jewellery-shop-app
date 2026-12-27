package app.jewel.audit;

import app.jewel.shared.input.GstNumber;
import app.jewel.shared.request.RequestId;
import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Writes the shop's audit rows, in the same transaction as the change itself. */
@Component
public class Audit {

    private final JsonMapper json;
    private final Clock clock;

    Audit(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    /**
     * {@code before} and {@code after} are the record as it was and is; {@code before} is null for a new one, and
     * both may be null for an event. Only what differs is kept, and never a PAN.
     */
    public void record(JdbcClient tx, UUID tenantId, UUID memberId, String action, String entity, UUID entityId,
            Object before, Object after, String reason) {
        ObjectNode was = before == null ? json.createObjectNode() : json.valueToTree(before);
        ObjectNode is = after == null ? json.createObjectNode() : json.valueToTree(after);
        for (String field : List.copyOf(is.propertyNames())) {
            if (is.get(field).equals(was.get(field)) || !was.has(field) && is.get(field).isNull()) {
                was.remove(field);
                is.remove(field);
            }
        }
        boolean panChanged = is.has("pan");
        clean(was);
        clean(is);
        if (panChanged) {
            is.put("panChanged", true);
        }
        tx.sql("""
                insert into audit_log (tenant_id, at, by_member, action, entity, entity_id, old_value, new_value,
                                       reason, request_id)
                values (:t, :at, :by, :action, :entity, :id, cast(:old as jsonb), cast(:new as jsonb), :reason, :request)
                """).param("t", tenantId).param("at", DbTime.of(clock.instant())).param("by", memberId)
                .param("action", action).param("entity", entity).param("id", entityId)
                .param("old", was.isEmpty() ? null : was.toString()).param("new", is.isEmpty() ? null : is.toString())
                .param("reason", reason).param("request", RequestId.current()).update();
    }

    private static void clean(ObjectNode values) {
        values.remove(List.of("pan", "version", "id"));
        JsonNode gstin = values.get("gstin");
        if (gstin != null && gstin.isString()) {
            values.put("gstin", new GstNumber(gstin.stringValue()).masked()); // the number holds the PAN
        }
    }
}
