package app.jewel.orders.internal;

import app.jewel.jobs.PriceInput;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One item as the caller wants it. {@code id} is null for a new one. {@code usual} is what the charges are compared
 * with: those of the item now, or of the ornament type for a new item.
 */
public record ItemRequest(UUID id, UUID categoryId, UUID caratId, String description, String designNotes,
        LocalDate promisedOn, PriceInput price, Charges usual, String reason) {

    /** Free text must not reach a log by accident. */
    @Override
    public String toString() {
        return "ItemRequest[" + id + "]";
    }
}
