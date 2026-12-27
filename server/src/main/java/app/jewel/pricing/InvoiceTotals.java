package app.jewel.pricing;

import java.math.BigDecimal;

/** Bill totals. {@code total} is a whole rupee; {@code roundOff} is the difference to the exact sum. */
public record InvoiceTotals(BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal roundOff,
        BigDecimal total) {
}
