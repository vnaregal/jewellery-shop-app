package app.jewel.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

public class PricingItemTest {

    public static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    /** Builds an input; everything not named is zero. */
    static ItemInput item(String gross, String stone, Wastage wastage, String rate, String making, String minMaking,
            String stoneValue, String hallmark, String other, Discount discount, TaxRates tax) {
        return new ItemInput(bd(gross), bd(stone), bd("0"), wastage, bd(rate), bd(making), bd(minMaking),
                bd(stoneValue), bd(hallmark), bd(other), discount, tax);
    }

    static Wastage pct(String v) {
        return new Wastage(Wastage.Kind.PERCENT, bd(v));
    }

    static ItemInput p1() {
        return item("10.500", "0.500", pct("8"), "10000.00", "500.00", "0.00", "2000.00", "0", "0",
                Discount.none(), TaxRates.uniform(bd("3")));
    }

    public static ItemInput p2() {
        return item("10.900", "0.500", pct("8"), "10000.00", "500.00", "0.00", "2000.00", "0", "0",
                Discount.none(), TaxRates.uniform(bd("3")));
    }

    @Test
    void p1_estimate() {
        ItemResult r = Pricing.priceItem(p1());
        assertThat(r.netWeight().toPlainString()).isEqualTo("10.000");
        assertThat(r.wastageWeight().toPlainString()).isEqualTo("0.800");
        assertThat(r.metalValue().toPlainString()).isEqualTo("100000.00");
        assertThat(r.wastageValue().toPlainString()).isEqualTo("8000.00");
        assertThat(r.makingCharge().toPlainString()).isEqualTo("5400.00");
        assertThat(r.subtotal().toPlainString()).isEqualTo("115400.00");
        assertThat(r.cgst().toPlainString()).isEqualTo("1731.00");
        assertThat(r.sgst().toPlainString()).isEqualTo("1731.00");
        assertThat(r.total().toPlainString()).isEqualTo("118862.00");
    }

    @Test
    void p2_finalBill() {
        ItemResult r = Pricing.priceItem(p2());
        assertThat(r.netWeight().toPlainString()).isEqualTo("10.400");
        assertThat(r.wastageWeight().toPlainString()).isEqualTo("0.832");
        assertThat(r.metalValue().toPlainString()).isEqualTo("104000.00");
        assertThat(r.wastageValue().toPlainString()).isEqualTo("8320.00");
        assertThat(r.makingCharge().toPlainString()).isEqualTo("5616.00");
        assertThat(r.subtotal().toPlainString()).isEqualTo("119936.00");
        assertThat(r.cgst().toPlainString()).isEqualTo("1799.04");
        assertThat(r.sgst().toPlainString()).isEqualTo("1799.04");
        assertThat(r.total().toPlainString()).isEqualTo("123534.08");
        assertThat(r.taxGroups()).hasSize(1);
    }

    @Test
    void p4_minimumMaking() {
        ItemResult r = Pricing.priceItem(item("1.000", "0", pct("8"), "10000.00", "500.00", "800.00", "0", "0", "0",
                Discount.none(), TaxRates.NONE));
        assertThat(r.makingCharge().toPlainString()).isEqualTo("800.00");
        assertThat(r.minimumUsed()).isTrue();
    }

    @Test
    void p5_noGst() {
        ItemInput in = p2();
        ItemResult r = Pricing.priceItem(new ItemInput(in.grossWeight(), in.stoneWeight(), in.otherWeight(),
                in.wastage(), in.rate(), in.makingRate(), in.minMaking(), in.stoneValue(), in.hallmarkCharge(),
                in.otherCharge(), in.discount(), TaxRates.NONE));
        assertThat(r.cgst().toPlainString()).isEqualTo("0.00");
        assertThat(r.sgst().toPlainString()).isEqualTo("0.00");
        assertThat(r.total().toPlainString()).isEqualTo("119936.00");
    }

    @Test
    void p6_fixedWastagePercentDiscount() {
        ItemResult r = Pricing.priceItem(item("4.200", "0.200", new Wastage(Wastage.Kind.GRAMS, bd("0.300")),
                "8182.00", "600.00", "0.00", "3500.00", "0", "53.00",
                new Discount(Discount.Kind.PERCENT, bd("2.5")), TaxRates.uniform(bd("3"))));
        assertThat(r.discount().toPlainString()).isEqualTo("1032.89");
        assertThat(r.subtotal().toPlainString()).isEqualTo("40282.71");
        assertThat(r.total().toPlainString()).isEqualTo("41491.19");
    }

    @Test
    void halfUpAtBoundary() {
        ItemResult r = Pricing.priceItem(item("0.001", "0", pct("0"), "5.00", "0", "0", "0", "0", "0",
                Discount.none(), TaxRates.NONE));
        assertThat(r.metalValue().toPlainString()).isEqualTo("0.01");
    }

    @Test
    void rejectsBadWeights() {
        ItemInput stoneAboveGross = item("1.000", "1.500", pct("0"), "5.00", "0", "0", "0", "0", "0",
                Discount.none(), TaxRates.NONE);
        ItemInput zeroNet = item("1.000", "1.000", pct("0"), "5.00", "0", "0", "0", "0", "0",
                Discount.none(), TaxRates.NONE);
        for (ItemInput in : new ItemInput[] {stoneAboveGross, zeroNet}) {
            assertThatThrownBy(() -> Pricing.priceItem(in))
                    .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.code()).isEqualTo("WEIGHT_INVALID"));
        }
    }

    @Test
    void rejectsOversizedDiscount() {
        // sum of metal, wastage, making, stone, hallmark, other = 115400.00 for p1
        ItemInput in = item("10.500", "0.500", pct("8"), "10000.00", "500.00", "0.00", "2000.00", "0", "0",
                new Discount(Discount.Kind.AMOUNT, bd("115400.01")), TaxRates.uniform(bd("3")));
        assertThatThrownBy(() -> Pricing.priceItem(in))
                .isInstanceOfSatisfying(PricingException.class, e -> assertThat(e.code()).isEqualTo("DISCOUNT_TOO_HIGH"));
    }
}
