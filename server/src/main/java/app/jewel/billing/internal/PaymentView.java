package app.jewel.billing.internal;

import app.jewel.jobs.Jobs.Balance;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A payment as owner and staff see it. {@code direction} is 1 for money received and -1 for money given back. */
public record PaymentView(UUID id, UUID jobId, String jobNumber, UUID customerId, String customerName, String number,
        String kind, String method, BigDecimal amount, int direction, String reference, UUID originalId, String reason,
        boolean reversed, LocalDate businessDate, String by, Instant at) {

    /** The answer to a payment, with what is left to pay. */
    public record Taken(PaymentView payment, Balance balance) {
    }

    /** The answer to a refund or reversal. */
    public record Corrected(List<PaymentView> payments, Balance balance) {
    }

    @Override
    public String toString() {
        return "PaymentView[" + id + "]";
    }
}
