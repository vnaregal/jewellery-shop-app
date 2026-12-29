package app.jewel.jobs;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** {@code number} and {@code bookedAt} are null until the work is booked. */
public record Job(UUID id, String number, UUID customerId, String status, BigDecimal estimateTotal,
        LocalDate businessDate, Instant bookedAt, Instant closedAt, String statusReason, UUID createdBy,
        Instant createdAt, int version) {

    public Job withStatus(String next) {
        return new Job(id, number, customerId, next, estimateTotal, businessDate, bookedAt, closedAt, statusReason,
                createdBy, createdAt, version);
    }

    public Job withTotal(BigDecimal total) {
        return new Job(id, number, customerId, status, total, businessDate, bookedAt, closedAt, statusReason, createdBy,
                createdAt, version);
    }

    public Job withCustomer(UUID customer) {
        return new Job(id, number, customer, status, estimateTotal, businessDate, bookedAt, closedAt, statusReason,
                createdBy, createdAt, version);
    }

    public Job booked(String newNumber, LocalDate day, Instant at) {
        return new Job(id, newNumber, customerId, status, estimateTotal, day, at, closedAt, statusReason, createdBy,
                createdAt, version);
    }

    public Job closed(String next, String reason, Instant at) {
        return new Job(id, number, customerId, next, estimateTotal, businessDate, bookedAt, at, reason, createdBy,
                createdAt, version);
    }

    /** The reason is free text, so it must not reach a log by accident. */
    @Override
    public String toString() {
        return "Job[" + id + ", " + status + "]";
    }
}
