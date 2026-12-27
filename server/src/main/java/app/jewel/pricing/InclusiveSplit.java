package app.jewel.pricing;

import java.math.BigDecimal;

/** An amount that already includes GST, split into taxable value and the two tax halves. */
public record InclusiveSplit(BigDecimal taxable, BigDecimal cgst, BigDecimal sgst) {
}
