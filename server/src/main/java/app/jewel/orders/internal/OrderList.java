package app.jewel.orders.internal;

import app.jewel.billing.Bills;
import app.jewel.customers.Customers;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Work;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Page;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The order list. Each module reads its own tables, so the filters first become a set of order IDs. */
@Component
public class OrderList {

    private static final Set<String> BEING_MADE = Set.of("BOOKED", "IN_PROGRESS");

    private final Jobs jobs;
    private final Bills bills;
    private final ItemStore items;
    private final Work work;
    private final Customers customers;
    private final ShopDay days;

    OrderList(Jobs jobs, Bills bills, ItemStore items, Work work, Customers customers, ShopDay days) {
        this.jobs = jobs;
        this.bills = bills;
        this.items = items;
        this.work = work;
        this.customers = customers;
        this.days = days;
    }

    /** Newest first. {@code status} and {@code goldsmithId} may be null. */
    public Page<OrderRow> page(JdbcClient tx, Principal person, String status, boolean overdue, boolean billNeeded, UUID goldsmithId,
            String cursor, int limit) {
        Jobs.After after = Cursor.read(cursor, 2, p -> new Jobs.After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        LocalDate today = days.today(tx, person.tenantId());
        Set<String> statuses = new HashSet<>(status == null ? OrderFilters.ORDER : List.of(status));
        Set<UUID> only = null;
        if (overdue) {
            statuses.retainAll(BEING_MADE);
            only = items.jobsWithLateItems(tx, today);
        }
        if (billNeeded) {
            Set<UUID> toBill = bills.toBillAgain(tx);
            statuses.retainAll(Set.of("DELIVERED"));
            only = only == null ? toBill : only;
            only.retainAll(toBill);
        }
        if (goldsmithId != null) {
            Set<UUID> theirs = items.jobsOf(tx, work.itemsOf(tx, goldsmithId));
            if (only != null) {
                theirs.retainAll(only);
            }
            only = theirs;
        }
        Page<Job> page = Page.of(jobs.newest(tx, Orders.TYPE, statuses, only, after, limit + 1), limit,
                j -> Cursor.write(j.createdAt().toString(), j.id().toString()));
        return new Page<>(rows(tx, page.items(), today), page.nextCursor());
    }

    private List<OrderRow> rows(JdbcClient tx, List<Job> shown, LocalDate today) {
        Set<UUID> toBill = bills.toBillAgain(tx, shown.stream().filter(j -> j.status().equals("DELIVERED")).map(Job::id).toList());
        Map<UUID, List<Item>> itemsOf = items.ofJobs(tx, shown.stream().map(Job::id).toList()).stream()
                .filter(i -> !i.removed()).collect(Collectors.groupingBy(Item::jobId));
        Map<UUID, String> names = customers.names(tx, shown.stream().map(Job::customerId).collect(Collectors.toSet()));
        return shown.stream().map(j -> {
            List<Item> its = itemsOf.getOrDefault(j.id(), List.of());
            LocalDate next = its.stream().filter(i -> !i.ready() && !i.cancelled()).map(Item::promisedOn)
                    .filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null);
            return new OrderRow(j.id(), j.number(), j.status(), j.customerId(), names.get(j.customerId()), j.estimateTotal(),
                    j.bookedAt() != null, its.size(), next,
                    BEING_MADE.contains(j.status()) && next != null && next.isBefore(today),
                    toBill.contains(j.id()), j.createdAt());
        }).toList();
    }
}
