package app.jewel.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Every price calculation (LLD 6). Pure code: no database, no clock. */
public final class Pricing {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWO_HUNDRED = new BigDecimal("200");

    private Pricing() {
    }

    static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal round3(BigDecimal v) {
        return v.setScale(3, RoundingMode.HALF_UP);
    }

    /** One ornament, LLD 6.1 steps 1 to 10. */
    public static ItemResult priceItem(ItemInput in) {
        // 1. Net weight
        BigDecimal net = round3(in.grossWeight().subtract(in.stoneWeight()).subtract(in.otherWeight()));
        if (in.grossWeight().signum() < 0 || in.stoneWeight().signum() < 0 || in.otherWeight().signum() < 0
                || net.signum() <= 0) {
            throw new PricingException("WEIGHT_INVALID");
        }
        // 2. Wastage weight
        BigDecimal wastageWeight = in.wastage().kind() == Wastage.Kind.PERCENT
                ? round3(net.multiply(in.wastage().value()).divide(HUNDRED))
                : round3(in.wastage().value());
        // 3-4. Metal and wastage value
        BigDecimal metal = round2(net.multiply(in.rate()));
        BigDecimal wastageValue = round2(wastageWeight.multiply(in.rate()));
        // 5. Making charge, with the minimum
        BigDecimal makingCalc = round2(net.add(wastageWeight).multiply(in.makingRate()));
        boolean minimumUsed = makingCalc.compareTo(in.minMaking()) < 0;
        BigDecimal making = minimumUsed ? round2(in.minMaking()) : makingCalc;
        // 6. Other parts
        BigDecimal stone = round2(in.stoneValue());
        BigDecimal hallmark = round2(in.hallmarkCharge());
        BigDecimal other = round2(in.otherCharge());
        BigDecimal sum = metal.add(wastageValue).add(making).add(stone).add(hallmark).add(other);
        // 7. Discount
        BigDecimal discount = switch (in.discount().kind()) {
            case NONE -> round2(BigDecimal.ZERO);
            case AMOUNT -> round2(in.discount().value());
            case PERCENT -> round2(sum.multiply(in.discount().value()).divide(HUNDRED));
        };
        if (discount.compareTo(sum) > 0) {
            throw new PricingException("DISCOUNT_TOO_HIGH");
        }
        // 8. Subtotal
        BigDecimal subtotal = sum.subtract(discount);
        // 9. GST (single rate only for now; mixed rates come with the grouping rule)
        TaxRates t = in.tax();
        if (t.metal().compareTo(t.making()) != 0 || t.metal().compareTo(t.stone()) != 0
                || t.metal().compareTo(t.hallmark()) != 0 || t.metal().compareTo(t.other()) != 0) {
            throw new UnsupportedOperationException("mixed GST rates");
        }
        BigDecimal half = round2(subtotal.multiply(t.metal()).divide(TWO_HUNDRED));
        TaxGroup group = new TaxGroup(t.metal(), subtotal, half, half);
        // 10. Item total
        BigDecimal total = subtotal.add(half).add(half);
        return new ItemResult(net, wastageWeight, metal, wastageValue, making, minimumUsed, stone, discount,
                subtotal, List.of(group), half, half, total);
    }
}
