package app.jewel.pricing;

import java.math.BigDecimal;
import java.util.List;

public record ItemResult(
        BigDecimal netWeight,
        BigDecimal wastageWeight,
        BigDecimal metalValue,
        BigDecimal wastageValue,
        BigDecimal makingCharge,
        boolean minimumUsed,
        BigDecimal stoneValue,
        BigDecimal discount,
        BigDecimal subtotal,
        List<TaxGroup> taxGroups,
        BigDecimal cgst,
        BigDecimal sgst,
        BigDecimal total) {
}
