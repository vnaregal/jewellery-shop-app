package app.jewel.jobs;

import app.jewel.jobs.internal.JobStore;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.time.ShopDay;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The job row behind an order, repair or sale. A call that changes the work first calls {@link #lock}, so each job has
 * one writer at a time (LLD 5.1). Call everything inside the shop's own transaction.
 */
@Component
public class Jobs {

    /** {@code itemId} is null for a step of the whole job. A note without a step has the same status twice. */
    public record Step(UUID id, UUID itemId, String oldStatus, String newStatus, String note, UUID by, Instant at) {
        @Override
        public String toString() {
            return "Step[" + id + "]";
        }
    }

    public record Balance(boolean estimated, BigDecimal billTotal, BigDecimal netPayments, BigDecimal due) {
    }

    /**
     * What a customer owes for finished work, will owe for booked work, and is owed by the shop. Estimates and cancelled jobs
     * count in none of them.
     */
    public record Money(BigDecimal owes, BigDecimal dueLater, BigDecimal shopOwes) {
    }

    /** The last row of the page before. */
    public record After(Instant createdAt, UUID id) {
    }

    private final JobStore store;
    private final ShopDay days;
    private final Clock clock;

    Jobs(JobStore store, ShopDay days, Clock clock) {
        this.store = store;
        this.days = days;
        this.clock = clock;
    }

    public Job create(JdbcClient tx, UUID tenantId, String type, UUID customerId, String status, UUID memberId) {
        UUID id = store.add(tx, tenantId, type, customerId, status, days.today(tx, tenantId), memberId, clock.instant());
        return store.find(tx, type, id, false).orElseThrow();
    }

    public Optional<Job> find(JdbcClient tx, String type, UUID id) {
        return store.find(tx, type, id, false);
    }

    /** A job of any type. */
    public Optional<Job> find(JdbcClient tx, UUID id) {
        return store.find(tx, null, id, false);
    }

    /** The whole number, such as ORD-1001. */
    public Optional<Job> byNumber(JdbcClient tx, String number) {
        return store.byNumber(tx, number);
    }

    public Map<UUID, Job> all(JdbcClient tx, Collection<UUID> ids) {
        return store.all(tx, ids).stream().collect(Collectors.toMap(Job::id, j -> j));
    }

    public Set<UUID> ofCustomer(JdbcClient tx, UUID customerId) {
        return store.ofCustomer(tx, customerId);
    }

    /** The customer of each job. */
    public Map<UUID, UUID> customers(JdbcClient tx, Collection<UUID> jobIds) {
        return store.customers(tx, jobIds);
    }

    /** Newest first. {@code only} is null when every job may be shown, {@code after} for the first page. */
    public List<Job> newest(JdbcClient tx, String type, Set<String> statuses, Set<UUID> only, After after, int limit) {
        return store.newest(tx, type, statuses, only, after, limit);
    }

    /** One customer's jobs of every type and status, newest first. */
    public List<Job> newestOf(JdbcClient tx, UUID customerId, After after, int limit) {
        return store.newestOf(tx, customerId, after, limit);
    }

    /** What is open between the shop and this customer. */
    public Money money(JdbcClient tx, UUID customerId) {
        return store.money(tx, customerId);
    }

    /** Waits until nobody else changes this job. */
    public Job lock(JdbcClient tx, String type, UUID id) {
        return store.find(tx, type, id, true).orElseThrow(ApiException::notFound);
    }

    /** The same for a job of any type. */
    public Job lock(JdbcClient tx, UUID id) {
        return store.find(tx, null, id, true).orElseThrow(ApiException::notFound);
    }

    /** All jobs of these customers, locked in the order of their IDs. Lock the customers afterwards, never before. */
    public List<Job> lockOf(JdbcClient tx, Collection<UUID> customerIds) {
        return store.lockOf(tx, customerIds);
    }

    /** The jobs must be locked. An open screen of theirs gets VERSION_CHANGED. */
    public void moveTo(JdbcClient tx, List<Job> moved, UUID customerId) {
        store.moveTo(tx, moved.stream().map(Job::id).toList(), customerId);
    }

    public Job save(JdbcClient tx, Job job) {
        if (!store.change(tx, job)) {
            throw ApiException.versionChanged();
        }
        return new Job(job.id(), job.type(), job.number(), job.customerId(), job.status(), job.estimateTotal(), job.retained(),
                job.businessDate(),
                job.bookedAt(), job.closedAt(), job.statusReason(), job.createdBy(), job.createdAt(), job.version() + 1);
    }

    public void step(JdbcClient tx, UUID tenantId, UUID jobId, UUID itemId, String oldStatus, String newStatus,
            String note, UUID memberId) {
        store.addStep(tx, tenantId, jobId, itemId, oldStatus, newStatus, note, memberId, clock.instant());
    }

    /** Oldest first. */
    public List<Step> steps(JdbcClient tx, UUID jobId) {
        return store.steps(tx, jobId);
    }

    /** The steps of each of these items, oldest first. */
    public Map<UUID, List<Step>> itemSteps(JdbcClient tx, Collection<UUID> itemIds) {
        return store.itemSteps(tx, itemIds).stream().collect(Collectors.groupingBy(Step::itemId));
    }

    /** The numbers of those that are booked. */
    public Map<UUID, String> numbers(JdbcClient tx, Collection<UUID> jobIds) {
        return store.numbers(tx, jobIds);
    }

    /** The handover, once for each job. {@code approvedBy} is the owner who allowed the credit, or null. */
    public void deliver(JdbcClient tx, UUID tenantId, UUID jobId, String recipient, BigDecimal credit, UUID approvedBy,
            UUID memberId) {
        store.deliver(tx, tenantId, jobId, new Delivery(recipient, credit, approvedBy, memberId, clock.instant()));
    }

    public Optional<Delivery> delivery(JdbcClient tx, UUID jobId) {
        return store.delivery(tx, jobId);
    }

    public Balance balance(JdbcClient tx, UUID jobId) {
        return store.balances(tx, List.of(jobId)).get(jobId);
    }

    public Map<UUID, Balance> balances(JdbcClient tx, Collection<UUID> jobIds) {
        return store.balances(tx, jobIds);
    }
}
