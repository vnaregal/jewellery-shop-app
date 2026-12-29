package app.jewel.orders.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One line of the order list. {@code nextPromisedOn} is the earliest date of an item that is not finished. */
public record OrderRow(UUID id, String number, String status, UUID customerId, String customerName, BigDecimal total,
        boolean rateLocked, int itemCount, LocalDate nextPromisedOn, boolean overdue, boolean billNeeded, Instant createdAt) {

    /** Names must not reach a log by accident. */
    @Override
    public String toString() {
        return "OrderRow[" + id + "]";
    }
}
