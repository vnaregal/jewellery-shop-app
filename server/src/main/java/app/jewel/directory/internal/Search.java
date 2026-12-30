package app.jewel.directory.internal;

import app.jewel.billing.Bills;
import app.jewel.billing.Bills.Found;
import app.jewel.customers.Customers;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Finds people, and orders by the number on any of their papers (LLD 8.4). The typed text can be a name: never log it. */
@Component
public class Search {

    private static final int MOST = 10;
    private static final String ORDER = "ORD";

    public record Result(List<Customers.Entry> customers, List<FoundJob> jobs) {
    }

    /** An order comes once for each of its documents that was found. */
    public record FoundJob(UUID id, String type, String number, String status, UUID customerId, String customerName, FoundBy foundBy) {
        @Override
        public String toString() {
            return "FoundJob[" + id + "]";
        }
    }

    public record FoundBy(String kind, String number, boolean cancelled) {
    }

    private final Customers customers;
    private final Jobs jobs;
    private final Bills bills;

    Search(Customers customers, Jobs jobs, Bills bills) {
        this.customers = customers;
        this.jobs = jobs;
        this.bills = bills;
    }

    /** {@code typed} is null when there is nothing to search for. */
    public Result find(JdbcClient tx, String typed) {
        if (typed == null) {
            return new Result(List.of(), List.of());
        }
        return new Result(customers.search(tx, typed, MOST), DocumentNumber.parse(typed).map(n -> documents(tx, n)).orElse(List.of()));
    }

    /** The order itself first, then bills, then receipts and refunds. */
    private List<FoundJob> documents(JdbcClient tx, DocumentNumber n) {
        List<Found> found = new ArrayList<>();
        if (n.year() == null && (n.letters() == null || n.letters().equals(ORDER))) {
            Optional<Job> order = jobs.byNumber(tx, ORDER + "-" + n.digits());
            order.ifPresent(j -> found.add(new Found(j.id(), "ORDER", j.number(), j.status().equals("CANCELLED"))));
        }
        found.addAll(bills.byNumber(tx, n.letters(), n.year(), n.digits(), MOST));
        List<Found> shown = found.stream().limit(MOST).toList();
        Map<UUID, Job> theirs = jobs.all(tx, shown.stream().map(Found::jobId).toList());
        Map<UUID, String> names = customers.names(tx, theirs.values().stream().map(Job::customerId).toList());
        return shown.stream().map(f -> {
            Job j = theirs.get(f.jobId());
            return new FoundJob(j.id(), j.type(), j.number(), j.status(), j.customerId(), names.get(j.customerId()),
                    new FoundBy(f.kind(), f.number(), f.cancelled()));
        }).toList();
    }
}
