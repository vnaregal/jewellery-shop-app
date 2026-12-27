package app.jewel.pricing;

import java.math.BigDecimal;

public record ItemInput(
        BigDecimal grossWeight,
        BigDecimal stoneWeight,
        BigDecimal otherWeight,
        Wastage wastage,
        BigDecimal rate,
        BigDecimal makingRate,
        BigDecimal minMaking,
        BigDecimal stoneValue,
        BigDecimal hallmarkCharge,
        BigDecimal otherCharge,
        Discount discount,
        TaxRates tax) {
}
