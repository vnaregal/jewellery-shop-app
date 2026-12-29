package app.jewel.jobs;

import app.jewel.pricing.ItemResult;
import java.math.BigDecimal;
import java.util.UUID;

/** One calculation: what was entered, the rate, and the result. {@code id} is null until it is saved. */
public record Price(UUID id, UUID rateId, BigDecimal rate, PriceInput input, ItemResult result, String changeReason) {

    /** True when the customer would see the same price, made up in the same way. */
    public boolean same(Price other) {
        return rate.compareTo(other.rate) == 0 && input.equals(other.input) && result.equals(other.result);
    }

    @Override
    public String toString() {
        return "Price[" + id + "]";
    }
}
