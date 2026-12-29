package app.jewel.jobs;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The handover of a job. {@code creditApprovedBy} is null when nothing was left to pay. */
public record Delivery(String recipient, BigDecimal creditAmount, UUID creditApprovedBy, UUID by, Instant at) {

    /** The recipient must not reach a log by accident. */
    @Override
    public String toString() {
        return "Delivery[" + at + "]";
    }
}
