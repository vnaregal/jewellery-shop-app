package app.jewel.jobs;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** {@code type} is ORDER, REPAIR or SALE. {@code retained} is the part of an advance that the shop kept. {@code number} and {@code bookedAt} are null until the work is booked. */
public record Job(UUID id, String type, String number, UUID customerId, String status, BigDecimal estimateTotal,
        BigDecimal retained, LocalDate businessDate, Instant bookedAt, Instant closedAt, String statusReason, UUID createdBy,
        Instant createdAt, int version) {

    public Job withStatus(String next) {
        return new Job(id, type, number, customerId, next, estimateTotal, retained, businessDate, bookedAt, closedAt, statusReason,
                createdBy, createdAt, version);
    }

    public Job withTotal(BigDecimal total) {
        return new Job(id, type, number, customerId, status, total, retained, businessDate, bookedAt, closedAt, statusReason, createdBy,
                createdAt, version);
    }

    public Job withRetained(BigDecimal kept) {
        return new Job(id, type, number, customerId, status, estimateTotal, kept, businessDate, bookedAt, closedAt,
                statusReason, createdBy, createdAt, version);
    }

    public Job withCustomer(UUID customer) {
        return new Job(id, type, number, customer, status, estimateTotal, retained, businessDate, bookedAt, closedAt, statusReason,
                createdBy, createdAt, version);
    }

    public Job booked(String newNumber, LocalDate day, Instant at) {
        return new Job(id, type, newNumber, customerId, status, estimateTotal, retained, day, at, closedAt, statusReason, createdBy,
                createdAt, version);
    }

    public Job closed(String next, String reason, Instant at) {
        return new Job(id, type, number, customerId, next, estimateTotal, retained, businessDate, bookedAt, at, reason, createdBy,
                createdAt, version);
    }

    /** The reason is free text, so it must not reach a log by accident. */
    @Override
    public String toString() {
        return "Job[" + id + ", " + status + "]";
    }
}
