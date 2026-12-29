package app.jewel.orders.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One ornament of an order. The rate is locked, and {@code estimateId} never null, once the order is booked. */
public record Item(UUID id, UUID jobId, int lineNo, UUID categoryId, UUID caratId, String description, String designNotes,
        LocalDate promisedOn, String status, BigDecimal lockedRate, UUID lockedRateId, Instant lockedAt, UUID estimateId,
        UUID finalId, String huid, String cancelReason, int version) {

    /** Free text must not reach a log by accident. */
    @Override
    public String toString() {
        return "Item[" + id + ", " + status + "]";
    }
}
