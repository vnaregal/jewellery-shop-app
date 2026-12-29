package app.jewel.directory.internal;

import app.jewel.audit.Audit;
import app.jewel.customers.CustomerAnswer;
import app.jewel.customers.Customers;
import app.jewel.customers.Customers.Locked;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Two records of one person become one (FR-CUS-03). */
@Component
public class Merging {

    private record Merged(UUID duplicateId, int jobsMoved) {
    }

    private final Customers customers;
    private final Jobs jobs;
    private final Audit audit;

    Merging(Customers customers, Jobs jobs, Audit audit) {
        this.customers = customers;
        this.jobs = jobs;
        this.audit = audit;
    }

    /** The versions are those the owner saw. */
    public CustomerAnswer merge(JdbcClient tx, Principal person, UUID keptId, int version, UUID duplicateId, int duplicateVersion) {
        if (keptId.equals(duplicateId)) {
            throw ApiException.invalidField("duplicateId");
        }
        List<UUID> both = List.of(keptId, duplicateId);
        List<Job> theirs = jobs.lockOf(tx, both);
        Map<UUID, Locked> now = customers.lockForClosing(tx, both);
        Locked kept = now.get(keptId);
        Locked duplicate = now.get(duplicateId);
        if (!kept.open() || !duplicate.open()) {
            throw new ApiException(409, "CUSTOMER_CLOSED");
        }
        if (kept.version() != version || duplicate.version() != duplicateVersion || !allLocked(tx, both, theirs)) {
            throw ApiException.versionChanged();
        }
        customers.absorb(tx, keptId, duplicateId);
        List<Job> moved = theirs.stream().filter(j -> j.customerId().equals(duplicateId)).toList();
        jobs.moveTo(tx, moved, keptId);
        audit.record(tx, person.tenantId(), person.membershipId(), "CUSTOMERS_MERGED", "customer", keptId, null,
                new Merged(duplicateId, moved.size()), null);
        return customers.answer(tx, keptId);
    }

    /** An order may have been added after the jobs were locked. Now that the customers are locked, none can be. */
    private boolean allLocked(JdbcClient tx, List<UUID> ids, List<Job> locked) {
        Set<UUID> there = new HashSet<>();
        ids.forEach(id -> there.addAll(jobs.ofCustomer(tx, id)));
        return locked.stream().map(Job::id).collect(Collectors.toSet()).containsAll(there);
    }
}
