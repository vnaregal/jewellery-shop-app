package app.jewel.directory.internal;

import app.jewel.audit.Audit;
import app.jewel.customers.Customers;
import app.jewel.directory.internal.CustomerPages.CustomerPage;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Jobs.Balance;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Erases a person's details when the shop no longer needs them (FR-CUS-04). Issued bills keep their copy. */
@Component
public class Hiding {

    private static final int MOST_NAMED = 10;

    /** An order that must be finished first. {@code number} is null for an estimate. */
    private record Open(UUID id, String number) {
    }

    private record Hidden(int mergedRecords) {
    }

    private final Closing closing;
    private final Customers customers;
    private final Jobs jobs;
    private final CustomerPages pages;
    private final Audit audit;
    private final Clock clock;

    Hiding(Closing closing, Customers customers, Jobs jobs, CustomerPages pages, Audit audit, Clock clock) {
        this.closing = closing;
        this.customers = customers;
        this.jobs = jobs;
        this.pages = pages;
        this.audit = audit;
        this.clock = clock;
    }

    public CustomerPage hide(JdbcClient tx, Principal person, UUID id, int version, String reason) {
        List<Job> theirs = closing.lock(tx, Map.of(id, version));
        Map<UUID, Balance> balances = jobs.balances(tx, theirs.stream().map(Job::id).toList());
        List<Open> open = theirs.stream().filter(j -> !finished(j, balances.get(j.id()))).sorted(Comparator.comparing(Job::createdAt))
                .limit(MOST_NAMED).map(j -> new Open(j.id(), j.number())).toList();
        if (!open.isEmpty()) {
            throw new ApiException(409, "JOBS_OPEN", Map.of("jobs", open));
        }
        int merged = customers.erase(tx, id, clock.instant());
        audit.record(tx, person.tenantId(), person.membershipId(), "CUSTOMER_HIDDEN", "customer", id, null, new Hidden(merged), reason);
        return pages.read(tx, id);
    }

    /** Nothing is left to do, and less than a rupee is owed either way. */
    private static boolean finished(Job job, Balance money) {
        boolean closed = switch (job.status()) {
            case "CANCELLED" -> true;
            case "DELIVERED" -> !money.estimated(); // a missing bill still needs the customer's details
            default -> false;
        };
        return closed && money.due().abs().compareTo(BigDecimal.ONE) < 0;
    }
}
