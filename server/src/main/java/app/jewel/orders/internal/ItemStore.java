package app.jewel.orders.internal;

import app.jewel.shared.time.DbTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Component;

@Component
public class ItemStore {

    /** One estimate in the history of an item. */
    record Version(UUID itemId, int versionNo, UUID calculationId, String reason, UUID by, Instant at) {
        @Override
        public String toString() {
            return "Version[" + itemId + ", " + versionNo + "]";
        }
    }

    private final Clock clock;

    ItemStore(Clock clock) {
        this.clock = clock;
    }

    /** Also the cancelled ones. */
    List<Item> ofJob(JdbcClient tx, UUID jobId) {
        return tx.sql("select * from order_item where job_id = :job order by line_no").param("job", jobId)
                .query(ItemStore::row).list();
    }

    /** The items of several orders, also the cancelled ones. */
    List<Item> ofJobs(JdbcClient tx, Collection<UUID> jobIds) {
        return tx.sql("select * from order_item where job_id = any(:ids) order by job_id, line_no")
                .param("ids", jobIds.toArray(UUID[]::new)).query(ItemStore::row).list();
    }

    /** The orders these items are in. */
    Set<UUID> jobsOf(JdbcClient tx, Collection<UUID> itemIds) {
        return new HashSet<>(tx.sql("select distinct job_id from order_item where id = any(:ids)")
                .param("ids", itemIds.toArray(UUID[]::new)).query(UUID.class).list());
    }

    /** Orders with an unfinished item that was promised for a day before {@code today}. */
    Set<UUID> jobsWithLateItems(JdbcClient tx, LocalDate today) {
        return new HashSet<>(tx.sql("""
                select distinct job_id from order_item
                where status in ('PENDING', 'IN_PROGRESS', 'QUALITY_CHECK') and promised_on < :today
                """).param("today", today).query(UUID.class).list());
    }

    Optional<Item> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from order_item where id = :id").param("id", id).query(ItemStore::row).optional();
    }

    /** Gives the ID of the new row; {@code i.id()} is not used. */
    UUID add(JdbcClient tx, UUID tenantId, Item i) {
        return values(tx.sql("""
                insert into order_item (tenant_id, job_id, line_no, category_id, carat_id, description, design_notes,
                    promised_on, status, locked_rate, locked_rate_id, locked_at, current_calculation_id,
                    final_calculation_id, owners_discount, huid, cancel_reason)
                values (:t, :job, :line, :category, :carat, :description, :notes, :promised, :status, :rate, :rateId,
                    :lockedAt, :estimate, :final, :owners, :huid, :reason)
                returning id
                """).param("t", tenantId).param("job", i.jobId()).param("line", i.lineNo()), i).query(UUID.class).single();
    }

    /** False when somebody else changed it first. */
    boolean change(JdbcClient tx, Item i) {
        return values(tx.sql("""
                update order_item set category_id = :category, carat_id = :carat, description = :description,
                    design_notes = :notes, promised_on = :promised, status = :status, locked_rate = :rate,
                    locked_rate_id = :rateId, locked_at = :lockedAt, current_calculation_id = :estimate,
                    final_calculation_id = :final, owners_discount = :owners, huid = :huid, cancel_reason = :reason, version = version + 1
                where id = :id and version = :version
                """).param("id", i.id()).param("version", i.version()), i).update() == 1;
    }

    private static StatementSpec values(StatementSpec sql, Item i) {
        return sql.param("category", i.categoryId()).param("carat", i.caratId()).param("description", i.description())
                .param("notes", i.designNotes()).param("promised", i.promisedOn()).param("status", i.status())
                .param("rate", i.lockedRate()).param("rateId", i.lockedRateId())
                .param("lockedAt", i.lockedAt() == null ? null : DbTime.of(i.lockedAt())).param("estimate", i.estimateId())
                .param("final", i.finalId()).param("owners", i.ownersDiscount()).param("huid", i.huid()).param("reason", i.cancelReason());
    }

    void addVersion(JdbcClient tx, UUID tenantId, UUID itemId, UUID calculationId, String reason, UUID memberId) {
        tx.sql("""
                insert into estimate_version (tenant_id, order_item_id, version_no, calculation_id, reason, created_by,
                                              created_at)
                select :t, :item, coalesce(max(version_no), 0) + 1, :calculation, :reason, :by, :now
                from estimate_version where order_item_id = :item
                """).param("t", tenantId).param("item", itemId).param("calculation", calculationId).param("reason", reason)
                .param("by", memberId).param("now", DbTime.of(clock.instant())).update();
    }

    /** Oldest first. */
    List<Version> versions(JdbcClient tx, Collection<UUID> itemIds) {
        return tx.sql("select * from estimate_version where order_item_id = any(:ids) order by order_item_id, version_no")
                .param("ids", itemIds.toArray(UUID[]::new))
                .query((r, n) -> new Version(r.getObject("order_item_id", UUID.class), r.getInt("version_no"),
                        r.getObject("calculation_id", UUID.class), r.getString("reason"),
                        r.getObject("created_by", UUID.class), DbTime.read(r, "created_at"))).list();
    }

    /** These items, earliest promised date first and those without one last. {@code status} and {@code after} may be null. */
    List<Item> page(JdbcClient tx, Collection<UUID> ids, String status, WorkReader.After after, int limit) {
        return tx.sql("""
                select * from order_item
                where id = any(:ids) and (cast(:status as text) is null or status = :status)
                  and (:first or (coalesce(promised_on, 'infinity'), id)
                       > (coalesce(cast(:day as date), 'infinity'), cast(:after as uuid)))
                order by coalesce(promised_on, 'infinity'), id limit :limit
                """).param("ids", ids.toArray(UUID[]::new)).param("status", status).param("first", after == null)
                .param("day", after == null ? null : after.promisedOn()).param("after", after == null ? null : after.id())
                .param("limit", limit).query(ItemStore::row).list();
    }

    private static Item row(ResultSet r, int n) throws SQLException {
        return new Item(r.getObject("id", UUID.class), r.getObject("job_id", UUID.class), r.getInt("line_no"),
                r.getObject("category_id", UUID.class), r.getObject("carat_id", UUID.class), r.getString("description"),
                r.getString("design_notes"), r.getObject("promised_on", LocalDate.class), r.getString("status"),
                r.getBigDecimal("locked_rate"), r.getObject("locked_rate_id", UUID.class), DbTime.read(r, "locked_at"),
                r.getObject("current_calculation_id", UUID.class), r.getObject("final_calculation_id", UUID.class),
                r.getBoolean("owners_discount"),
                r.getString("huid"), r.getString("cancel_reason"), r.getInt("version"));
    }
}
