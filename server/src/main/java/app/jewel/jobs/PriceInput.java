package app.jewel.jobs;

import java.math.BigDecimal;
import java.util.List;

/**
 * What a person can enter for the price of one ornament. Weights and wastage have three decimals, money and discount two.
 * {@code stones} is empty when the stone value was typed as one amount. {@code discountType} is AMOUNT, PERCENT or null.
 */
public record PriceInput(BigDecimal gross, BigDecimal stoneWeight, BigDecimal otherWeight, String wastageType,
        BigDecimal wastageValue, BigDecimal makingRate, BigDecimal minMaking, BigDecimal stoneValue, List<Stone> stones,
        BigDecimal hallmark, BigDecimal other, String discountType, BigDecimal discountValue) {
}
