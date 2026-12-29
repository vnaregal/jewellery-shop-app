package app.jewel.orders.internal;

import app.jewel.jobs.PriceView;
import app.jewel.jobs.Jobs.Balance;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** An order as owner and staff see it (LLD 8.5, 8.9). A goldsmith gets a {@code WorkView}. */
public record OrderView(UUID id, String number, String status, int version, UUID customerId, String customerName,
        LocalDate businessDate, Instant bookedAt, boolean rateLocked, String cancelReason, List<ItemView> items,
        Balance balance, BigDecimal retainedAmount, Bill bill, boolean billNeeded, Delivery delivery, List<Event> events) {

    /** The active bill. */
    public record Bill(UUID id, String number, LocalDate date, BigDecimal total) {
    }

    /** The handover. {@code creditAmount} is what was still to pay, and the owner who allowed it is named. */
    public record Delivery(String recipient, BigDecimal creditAmount, String creditApprovedBy, String by, Instant at) {
        @Override
        public String toString() {
            return "Delivery[" + at + "]";
        }
    }

    public record ItemView(UUID id, int lineNo, UUID categoryId, String category, String categoryKn, UUID caratId,
            String carat, String description, String designNotes, LocalDate promisedOn, String status,
            BigDecimal lockedRate, Instant lockedAt, UUID goldsmithId, String goldsmith, String huid, String cancelReason,
            int version, PriceView price, PriceView finalPrice, List<Estimate> estimates) {

        @Override
        public String toString() {
            return "ItemView[" + id + "]";
        }
    }

    public record Estimate(int versionNo, PriceView price, String reason, String by, Instant at) {
        @Override
        public String toString() {
            return "Estimate[" + versionNo + "]";
        }
    }

    public record Event(UUID itemId, String oldStatus, String newStatus, String note, String by, Instant at) {
        @Override
        public String toString() {
            return "Event[" + newStatus + "]";
        }
    }

    /** Names and notes must not reach a log by accident. */
    @Override
    public String toString() {
        return "OrderView[" + id + "]";
    }
}
