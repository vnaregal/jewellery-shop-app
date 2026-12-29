package app.jewel.jobs.internal;

import app.jewel.shared.time.DbTime;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class WorkStore {

    public void add(JdbcClient tx, UUID tenantId, UUID jobId, UUID itemId, UUID goldsmithId, UUID by, Instant at) {
        tx.sql("""
                insert into assignment (tenant_id, job_id, order_item_id, goldsmith_id, assigned_by, assigned_at)
                values (:t, :job, :item, :goldsmith, :by, :at)
                """).param("t", tenantId).param("job", jobId).param("item", itemId).param("goldsmith", goldsmithId)
                .param("by", by).param("at", DbTime.of(at)).update();
    }

    public void endItem(JdbcClient tx, UUID itemId, Instant at) {
        tx.sql("update assignment set ended_at = :at where order_item_id = :item and ended_at is null")
                .param("at", DbTime.of(at)).param("item", itemId).update();
    }

    public void endJob(JdbcClient tx, UUID jobId, Instant at) {
        tx.sql("update assignment set ended_at = :at where job_id = :job and ended_at is null")
                .param("at", DbTime.of(at)).param("job", jobId).update();
    }

    public Map<UUID, UUID> goldsmiths(JdbcClient tx, Collection<UUID> itemIds) {
        Map<UUID, UUID> out = new HashMap<>();
        tx.sql("select order_item_id, goldsmith_id from assignment where order_item_id = any(:ids) and ended_at is null")
                .param("ids", itemIds.toArray(UUID[]::new)).query(r -> {
                    out.put(r.getObject("order_item_id", UUID.class), r.getObject("goldsmith_id", UUID.class));
                });
        return out;
    }

    public List<UUID> itemsOf(JdbcClient tx, UUID goldsmithId) {
        return tx.sql("""
                select order_item_id from assignment
                where goldsmith_id = :goldsmith and ended_at is null and order_item_id is not null
                """).param("goldsmith", goldsmithId).query(UUID.class).list();
    }
}
