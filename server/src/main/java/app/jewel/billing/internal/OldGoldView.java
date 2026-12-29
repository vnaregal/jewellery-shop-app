package app.jewel.billing.internal;

import app.jewel.jobs.Jobs.Balance;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Old gold taken from a customer. {@code givenBack} is true when its payment was reversed. */
public record OldGoldView(UUID paymentId, UUID jobId, String jobNumber, UUID customerId, String customerName, String number,
        LocalDate businessDate, String description, UUID caratId, String carat, BigDecimal grossWeight,
        BigDecimal deductionWeight, BigDecimal netWeight, BigDecimal lossPercent, BigDecimal payableWeight, BigDecimal dayRate,
        BigDecimal rate, String rateReason, BigDecimal value, boolean givenBack) {

    /** The answer when it is taken, with what is left to pay. */
    public record Taken(@JsonUnwrapped OldGoldView gold, Balance balance) {
    }

    @Override
    public String toString() {
        return "OldGoldView[" + paymentId + "]";
    }
}
