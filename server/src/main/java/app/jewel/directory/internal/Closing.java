package app.jewel.directory.internal;

import app.jewel.customers.Customers;
import app.jewel.customers.Customers.Locked;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.shared.error.ApiException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What merging and hiding do first. */
@Component
class Closing {

    private final Customers customers;
    private final Jobs jobs;

    Closing(Customers customers, Jobs jobs) {
        this.customers = customers;
        this.jobs = jobs;
    }

    /** Locks these customers and all their jobs, which it returns. {@code versions} are those the owner saw. */
    List<Job> lock(JdbcClient tx, Map<UUID, Integer> versions) {
        List<Job> theirs = jobs.lockOf(tx, versions.keySet());
        Map<UUID, Locked> now = customers.lockForClosing(tx, versions.keySet());
        if (versions.keySet().stream().anyMatch(id -> !now.get(id).open())) {
            throw new ApiException(409, "CUSTOMER_CLOSED");
        }
        if (versions.entrySet().stream().anyMatch(v -> now.get(v.getKey()).version() != v.getValue())
                || !allLocked(tx, versions.keySet(), theirs)) {
            throw ApiException.versionChanged();
        }
        return theirs;
    }

    /** An order may have been added after the jobs were locked. Now that the customers are locked, none can be. */
    private boolean allLocked(JdbcClient tx, Set<UUID> ids, List<Job> locked) {
        Set<UUID> there = new HashSet<>();
        ids.forEach(id -> there.addAll(jobs.ofCustomer(tx, id)));
        return locked.stream().map(Job::id).collect(Collectors.toSet()).containsAll(there);
    }
}
