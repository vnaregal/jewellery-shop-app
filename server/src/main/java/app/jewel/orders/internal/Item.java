package app.jewel.orders.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One ornament of an order. The rate is locked once the order is booked. {@code ownersDiscount} is true while the discount
 * is one that the owner gave, so that it does not count towards the limit for staff.
 */
public record Item(UUID id, UUID jobId, int lineNo, UUID categoryId, UUID caratId, String description, String designNotes,
        LocalDate promisedOn, String status, BigDecimal lockedRate, UUID lockedRateId, Instant lockedAt, UUID estimateId,
        UUID finalId, boolean ownersDiscount, String huid, String cancelReason, int version) {

    /** Taken out of the draft before the order was booked. The server may not delete it, so it is kept but never shown. */
    boolean removed() {
        return cancelled() && cancelReason == null;
    }

    boolean cancelled() {
        return status.equals("CANCELLED");
    }

    boolean ready() {
        return status.equals("READY");
    }

    /** The calculation that counts now: the final one of a finished item, else the latest estimate. */
    UUID priceId() {
        return ready() ? finalId : estimateId;
    }

    static Item fresh(UUID jobId, int lineNo, ItemRequest r, UUID estimateId, boolean ownersDiscount) {
        return new Item(null, jobId, lineNo, r.categoryId(), r.caratId(), r.description(), r.designNotes(), r.promisedOn(),
                "PENDING", null, null, null, estimateId, null, ownersDiscount, null, null, 0);
    }

    Item with(ItemRequest r) {
        return new Item(id, jobId, lineNo, r.categoryId(), r.caratId(), r.description(), r.designNotes(), r.promisedOn(),
                status, lockedRate, lockedRateId, lockedAt, estimateId, finalId, ownersDiscount, huid, cancelReason, version);
    }

    Item withDetails(String newDescription, String newNotes, LocalDate newPromisedOn, String newHuid) {
        return new Item(id, jobId, lineNo, categoryId, caratId, newDescription, newNotes, newPromisedOn, status,
                lockedRate, lockedRateId, lockedAt, estimateId, finalId, ownersDiscount, newHuid, cancelReason, version);
    }

    Item withStatus(String next) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, next, lockedRate,
                lockedRateId, lockedAt, estimateId, finalId, ownersDiscount, huid, cancelReason, version);
    }

    Item cancelledWith(String reason) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, "CANCELLED",
                lockedRate, lockedRateId, lockedAt, estimateId, finalId, ownersDiscount, huid, reason, version);
    }

    Item locked(BigDecimal rate, UUID rateId, Instant at) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, status, rate, rateId,
                at, estimateId, finalId, ownersDiscount, huid, cancelReason, version);
    }

    Item withEstimate(UUID calculation) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, status, lockedRate,
                lockedRateId, lockedAt, calculation, finalId, ownersDiscount, huid, cancelReason, version);
    }

    Item withFinal(UUID calculation) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, status, lockedRate,
                lockedRateId, lockedAt, estimateId, calculation, ownersDiscount, huid, cancelReason, version);
    }

    Item withOwnersDiscount(boolean owners) {
        return new Item(id, jobId, lineNo, categoryId, caratId, description, designNotes, promisedOn, status, lockedRate,
                lockedRateId, lockedAt, estimateId, finalId, owners, huid, cancelReason, version);
    }

    /** Free text must not reach a log by accident. */
    @Override
    public String toString() {
        return "Item[" + id + ", " + status + "]";
    }
}
