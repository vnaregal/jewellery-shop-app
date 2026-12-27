package app.jewel.pricing;

import java.math.BigDecimal;

/** GST percent for each part of an item's price (FR-PRICE-07). METAL includes wastage. */
public record TaxRates(BigDecimal metal, BigDecimal making, BigDecimal stone, BigDecimal hallmark, BigDecimal other) {

    public static final TaxRates NONE = uniform(BigDecimal.ZERO);

    public static TaxRates uniform(BigDecimal rate) {
        return new TaxRates(rate, rate, rate, rate, rate);
    }
}
