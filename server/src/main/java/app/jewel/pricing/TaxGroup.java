package app.jewel.pricing;

import java.math.BigDecimal;

/** The part of a price taxed at one GST rate, with its CGST and SGST (equal halves). */
public record TaxGroup(BigDecimal rate, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst) {
}
