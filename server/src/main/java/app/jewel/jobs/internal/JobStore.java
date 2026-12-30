package app.jewel.jobs.internal;

import app.jewel.jobs.Delivery;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs.After;
import app.jewel.jobs.Jobs.Balance;
import app.jewel.jobs.Jobs.Money;
import app.jewel.jobs.Jobs.Step;
import app.jewel.shared.time.DbTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class JobStore {

    public UUID add(JdbcClient tx, UUID tenantId, String type, UUID customerId, String status, LocalDate day, UUID by,
            Instant at) {
        return tx.sql("""
                insert into job (tenant_id, type, customer_id, status, business_date, created_by, created_at)
                values (:t, :type, :customer, :status, :day, :by, :at) returning id
                """).param("t", tenantId).param("type", type).param("customer", customerId).param("status", status)
                .param("day", day).param("by", by).param("at", DbTime.of(at)).query(UUID.class).single();
    }

    /** {@code type} is null for a job of any type. */
    public Optional<Job> find(JdbcClient tx, String type, UUID id, boolean lock) {
        return tx.sql("select * from job where id = :id and type = coalesce(cast(:type as text), type)" + (lock ? " for update" : ""))
                .param("id", id).param("type", type).query(JobStore::row).optional();
    }

    public List<Job> newest(JdbcClient tx, String type, Set<String> statuses, Set<UUID> only, After after, int limit) {
        return tx.sql("""
                select * from job
                where type = :type and status = any(:statuses) and (:all or id = any(:only))
                  and (:first or (created_at, id) < (cast(:at as timestamptz), cast(:after as uuid)))
                order by created_at desc, id desc limit :limit
                """).param("type", type).param("statuses", statuses.toArray(String[]::new)).param("all", only == null)
                .param("only", only == null ? new UUID[0] : only.toArray(UUID[]::new)).param("first", after == null)
                .param("at", after == null ? null : DbTime.of(after.createdAt())).param("after", after == null ? null : after.id())
                .param("limit", limit).query(JobStore::row).list();
    }

    public List<Job> newestOf(JdbcClient tx, UUID customerId, After after, int limit) {
        return tx.sql("""
                select * from job
                where customer_id = :customer
                  and (:first or (created_at, id) < (cast(:at as timestamptz), cast(:after as uuid)))
                order by created_at desc, id desc limit :limit
                """).param("customer", customerId).param("first", after == null)
                .param("at", after == null ? null : DbTime.of(after.createdAt())).param("after", after == null ? null : after.id())
                .param("limit", limit).query(JobStore::row).list();
    }

    public Money money(JdbcClient tx, UUID customerId) {
        return tx.sql("""
                select coalesce(sum(b.due) filter (where b.due > 0 and j.status = 'DELIVERED'), 0.00) as owes,
                       coalesce(sum(b.due) filter (where b.due > 0 and j.status not in ('DELIVERED', 'CANCELLED')), 0.00) as due_later,
                       coalesce(-sum(b.due) filter (where b.due < 0), 0.00) as shop_owes
                from job j join job_balance b on b.job_id = j.id
                where j.customer_id = :customer and j.status <> 'DRAFT'
                """).param("customer", customerId)
                .query((r, n) -> new Money(r.getBigDecimal("owes"), r.getBigDecimal("due_later"), r.getBigDecimal("shop_owes"))).single();
    }

    public boolean change(JdbcClient tx, Job j) {
        return tx.sql("""
                update job set number = :number, customer_id = :customer, status = :status, estimate_total = :total,
                    retained_amount = :retained,
                    business_date = :day, booked_at = :booked, closed_at = :closed, status_reason = :reason,
                    version = version + 1
                where id = :id and version = :version
                """).param("number", j.number()).param("customer", j.customerId()).param("status", j.status())
                .param("total", j.estimateTotal()).param("retained", j.retained()).param("day", j.businessDate()).param("booked", time(j.bookedAt()))
                .param("closed", time(j.closedAt())).param("reason", j.statusReason()).param("id", j.id())
                .param("version", j.version()).update() == 1;
    }

    private static Object time(Instant at) {
        return at == null ? null : DbTime.of(at);
    }

    private static Job row(ResultSet r, int n) throws SQLException {
        return new Job(r.getObject("id", UUID.class), r.getString("type"), r.getString("number"), r.getObject("customer_id", UUID.class),
                r.getString("status"), r.getBigDecimal("estimate_total"), r.getBigDecimal("retained_amount"), r.getObject("business_date", LocalDate.class),
                DbTime.read(r, "booked_at"), DbTime.read(r, "closed_at"), r.getString("status_reason"),
                r.getObject("created_by", UUID.class), DbTime.read(r, "created_at"), r.getInt("version"));
    }

    public void addStep(JdbcClient tx, UUID tenantId, UUID jobId, UUID itemId, String oldStatus, String newStatus,
            String note, UUID by, Instant at) {
        tx.sql("""
                insert into progress_event (tenant_id, job_id, order_item_id, old_status, new_status, note, by_member, at)
                values (:t, :job, :item, :old, :new, :note, :by, :at)
                """).param("t", tenantId).param("job", jobId).param("item", itemId).param("old", oldStatus)
                .param("new", newStatus).param("note", note).param("by", by).param("at", DbTime.of(at)).update();
    }

    /** Steps saved in the same moment keep their order: IDs sort by time. */
    public List<Step> steps(JdbcClient tx, UUID jobId) {
        return tx.sql("select * from progress_event where job_id = :job order by at, id").param("job", jobId)
                .query(JobStore::step).list();
    }

    public List<Step> itemSteps(JdbcClient tx, Collection<UUID> itemIds) {
        return tx.sql("select * from progress_event where order_item_id = any(:ids) order by at, id")
                .param("ids", itemIds.toArray(UUID[]::new)).query(JobStore::step).list();
    }

    private static Step step(ResultSet r, int n) throws SQLException {
        return new Step(r.getObject("id", UUID.class), r.getObject("order_item_id", UUID.class), r.getString("old_status"),
                r.getString("new_status"), r.getString("note"), r.getObject("by_member", UUID.class), DbTime.read(r, "at"));
    }

    public Optional<Job> byNumber(JdbcClient tx, String number) {
        return tx.sql("select * from job where number = :number").param("number", number).query(JobStore::row).optional();
    }

    public List<Job> all(JdbcClient tx, Collection<UUID> ids) {
        return tx.sql("select * from job where id = any(:ids)").param("ids", ids.toArray(UUID[]::new)).query(JobStore::row).list();
    }

    public Set<UUID> ofCustomer(JdbcClient tx, UUID customerId) {
        return new HashSet<>(tx.sql("select id from job where customer_id = :c").param("c", customerId).query(UUID.class).list());
    }

    public Map<UUID, UUID> customers(JdbcClient tx, Collection<UUID> jobIds) {
        Map<UUID, UUID> out = new HashMap<>();
        tx.sql("select id, customer_id from job where id = any(:ids)").param("ids", jobIds.toArray(UUID[]::new)).query(r -> {
            out.put(r.getObject("id", UUID.class), r.getObject("customer_id", UUID.class));
        });
        return out;
    }

    public void deliver(JdbcClient tx, UUID tenantId, UUID jobId, Delivery d) {
        tx.sql("""
                insert into delivery (tenant_id, job_id, kind, recipient, credit_amount, credit_approved_by, by_member, at)
                values (:t, :job, 'DELIVERED', :recipient, :credit, :approved, :by, :at)
                """).param("t", tenantId).param("job", jobId).param("recipient", d.recipient())
                .param("credit", d.creditAmount()).param("approved", d.creditApprovedBy()).param("by", d.by())
                .param("at", DbTime.of(d.at())).update();
    }

    public Optional<Delivery> delivery(JdbcClient tx, UUID jobId) {
        return tx.sql("select * from delivery where job_id = :job").param("job", jobId)
                .query((r, n) -> new Delivery(r.getString("recipient"), r.getBigDecimal("credit_amount"),
                        r.getObject("credit_approved_by", UUID.class), r.getObject("by_member", UUID.class),
                        DbTime.read(r, "at"))).optional();
    }

    public Map<UUID, String> numbers(JdbcClient tx, Collection<UUID> jobIds) {
        Map<UUID, String> out = new HashMap<>();
        tx.sql("select id, number from job where id = any(:ids) and number is not null")
                .param("ids", jobIds.toArray(UUID[]::new)).query(r -> {
                    out.put(r.getObject("id", UUID.class), r.getString("number"));
                });
        return out;
    }

    public List<Job> lockOf(JdbcClient tx, Collection<UUID> customerIds) {
        return tx.sql("select * from job where customer_id = any(:customers) order by id for update")
                .param("customers", customerIds.toArray(UUID[]::new)).query(JobStore::row).list();
    }

    public void moveTo(JdbcClient tx, Collection<UUID> jobIds, UUID customerId) {
        tx.sql("update job set customer_id = :customer, version = version + 1 where id = any(:ids)")
                .param("customer", customerId).param("ids", jobIds.toArray(UUID[]::new)).update();
    }

    /** Without an active bill, the total is an estimate. */
    public Map<UUID, Balance> balances(JdbcClient tx, Collection<UUID> jobIds) {
        Map<UUID, Balance> out = new HashMap<>();
        tx.sql("select job_id, billed, bill_total, net_payments, due from job_balance where job_id = any(:ids)")
                .param("ids", jobIds.toArray(UUID[]::new)).query(r -> {
                    out.put(r.getObject("job_id", UUID.class), new Balance(!r.getBoolean("billed"), r.getBigDecimal("bill_total"),
                            r.getBigDecimal("net_payments").setScale(2), r.getBigDecimal("due")));
                });
        return out;
    }
}
