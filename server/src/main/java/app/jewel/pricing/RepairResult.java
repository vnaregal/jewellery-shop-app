package app.jewel.pricing;

import java.math.BigDecimal;
import java.util.List;

public record RepairResult(
        BigDecimal labour,
        BigDecimal goldValue,
        BigDecimal parts,
        BigDecimal other,
        BigDecimal discount,
        BigDecimal subtotal,
        List<TaxGroup> taxGroups,
        BigDecimal cgst,
        BigDecimal sgst,
        BigDecimal total,
        BigDecimal roundedTotal) {
}
