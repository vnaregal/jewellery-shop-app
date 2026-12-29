package app.jewel.orders.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An item as its goldsmith sees it (AC-13). It is a type of its own, so that a field added to {@link OrderView} cannot
 * reach a goldsmith. Never add a price, a reason or anything about the customer.
 */
public record WorkView(UUID itemId, UUID orderId, String orderNumber, String category, String categoryKn, String carat,
        String description, String designNotes, BigDecimal expectedGross, BigDecimal expectedStone, BigDecimal expectedNet,
        BigDecimal actualGross, BigDecimal actualStone, BigDecimal actualNet, LocalDate promisedOn, String status,
        int version, List<Event> events) {

    public record Event(String oldStatus, String newStatus, String note, Instant at) {
        @Override
        public String toString() {
            return "Event[" + newStatus + "]";
        }
    }

    /** Notes must not reach a log by accident. */
    @Override
    public String toString() {
        return "WorkView[" + itemId + "]";
    }
}
