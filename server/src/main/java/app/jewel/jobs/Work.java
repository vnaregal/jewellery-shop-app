package app.jewel.jobs;

import app.jewel.jobs.internal.WorkStore;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Which goldsmith has which item. The job must be locked before a change. */
@Component
public class Work {

    private final WorkStore store;
    private final Clock clock;

    Work(WorkStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Whoever has it now loses it in the same moment. With {@code goldsmithId} null, nobody has it. */
    public void give(JdbcClient tx, UUID tenantId, UUID jobId, UUID itemId, UUID goldsmithId, UUID memberId) {
        Instant now = clock.instant();
        store.endItem(tx, itemId, now);
        if (goldsmithId != null) {
            store.add(tx, tenantId, jobId, itemId, goldsmithId, memberId, now);
        }
    }

    public void endAll(JdbcClient tx, UUID jobId) {
        store.endJob(tx, jobId, clock.instant());
    }

    /** The goldsmith of each item that has one. */
    public Map<UUID, UUID> goldsmiths(JdbcClient tx, Collection<UUID> itemIds) {
        return store.goldsmiths(tx, itemIds);
    }

    public boolean isWith(JdbcClient tx, UUID itemId, UUID goldsmithId) {
        return goldsmithId.equals(store.goldsmiths(tx, List.of(itemId)).get(itemId));
    }

    /** The order items this goldsmith has now. */
    public List<UUID> itemsOf(JdbcClient tx, UUID goldsmithId) {
        return store.itemsOf(tx, goldsmithId);
    }
}
