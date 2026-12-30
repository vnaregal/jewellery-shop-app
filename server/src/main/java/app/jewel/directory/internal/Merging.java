package app.jewel.directory.internal;

import app.jewel.audit.Audit;
import app.jewel.customers.Customers;
import app.jewel.directory.internal.CustomerPages.CustomerPage;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Two records of one person become one (FR-CUS-03). */
@Component
public class Merging {

    /** With the orders by name: nothing else says which were the duplicate's, if the merge was wrong. */
    private record Merged(UUID duplicateId, List<UUID> jobsMoved) {
    }

    private final Closing closing;
    private final Customers customers;
    private final Jobs jobs;
    private final CustomerPages pages;
    private final Audit audit;

    Merging(Closing closing, Customers customers, Jobs jobs, CustomerPages pages, Audit audit) {
        this.closing = closing;
        this.customers = customers;
        this.jobs = jobs;
        this.pages = pages;
        this.audit = audit;
    }

    /** The versions are those the owner saw. */
    public CustomerPage merge(JdbcClient tx, Principal person, UUID keptId, int version, UUID duplicateId, int duplicateVersion) {
        if (keptId.equals(duplicateId)) {
            throw ApiException.invalidField("duplicateId");
        }
        List<Job> theirs = closing.lock(tx, Map.of(keptId, version, duplicateId, duplicateVersion));
        customers.absorb(tx, keptId, duplicateId);
        List<Job> moved = theirs.stream().filter(j -> j.customerId().equals(duplicateId)).toList();
        jobs.moveTo(tx, moved, keptId);
        audit.record(tx, person.tenantId(), person.membershipId(), "CUSTOMERS_MERGED", "customer", keptId, null,
                new Merged(duplicateId, moved.stream().map(Job::id).toList()), null);
        return pages.read(tx, keptId);
    }
}
