package app.jewel.billing.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One entry of money or old gold, in or out. Entries are never changed: {@code reversed} means that a later entry cancels
 * this one. {@code kind} is RECEIPT, REFUND or REVERSAL. The payer's PAN is not read back.
 */
public record Payment(UUID id, UUID jobId, String number, String kind, String method, BigDecimal amount, int direction,
        String reference, UUID originalId, String reason, boolean reversed, LocalDate businessDate, UUID by, Instant at) {

    boolean refund() {
        return kind.equals("REFUND");
    }

    boolean receipt() {
        return kind.equals("RECEIPT");
    }

    /** Free text must not reach a log by accident. */
    @Override
    public String toString() {
        return "Payment[" + id + "]";
    }
}
