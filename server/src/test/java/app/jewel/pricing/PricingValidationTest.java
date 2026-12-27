package app.jewel.pricing;

import static app.jewel.pricing.PricingItemTest.bd;
import static app.jewel.pricing.PricingItemTest.item;
import static app.jewel.pricing.PricingItemTest.pct;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PricingValidationTest {

    private static void refused(String code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(PricingException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    private static final TaxRates GST3 = TaxRates.uniform(bd("3"));

    @Test
    void itemRefusesNegativeMoneyAndBadRates() {
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "-2000.00", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "-1.00", "0", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "-5.00", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "-1.00", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "0", "-1.00", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("-1"), "10000.00", "500.00", "0", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", new Wastage(Wastage.Kind.GRAMS, bd("-0.300")), "10000.00", "500.00", "0", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "0.00", "500.00", "0", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "-10000.00", "500.00", "0", "0", "0", "0", Discount.none(), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "0", "0", new Discount(Discount.Kind.AMOUNT, bd("-100.00")), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "0", "0", new Discount(Discount.Kind.PERCENT, bd("101")), GST3)));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "0", "0", Discount.none(), TaxRates.uniform(bd("101")))));
        refused("FIELD_INVALID", () -> Pricing.priceItem(item("10.000", "0", pct("8"), "10000.00", "500.00", "0", "0", "0", "0", Discount.none(), TaxRates.uniform(bd("-1")))));
    }

    @Test
    void oldGoldRefusesBadLossAndRate() {
        refused("FIELD_INVALID", () -> Pricing.priceOldGold(bd("5.200"), bd("0.200"), bd("150"), bd("10000.00")));
        refused("FIELD_INVALID", () -> Pricing.priceOldGold(bd("5.200"), bd("0.200"), bd("-10"), bd("10000.00")));
        refused("FIELD_INVALID", () -> Pricing.priceOldGold(bd("5.200"), bd("0.200"), bd("4"), bd("0.00")));
    }

    @Test
    void repairRefusesMissingLabourAndNegativeParts() {
        BigDecimal five = bd("5");
        refused("FIELD_INVALID", () -> Pricing.priceRepair(new RepairInput(bd("2.000"), null, null, bd("0"), bd("10300.00"),
                bd("0"), bd("0"), Discount.none(), five, five, five, five)));
        refused("FIELD_INVALID", () -> Pricing.priceRepair(new RepairInput(bd("2.000"), bd("650.00"), null, bd("0"), bd("10300.00"),
                bd("-10.00"), bd("0"), Discount.none(), five, five, five, five)));
        refused("WEIGHT_INVALID", () -> Pricing.priceRepair(new RepairInput(bd("-2.000"), bd("650.00"), null, bd("0"), bd("10300.00"),
                bd("0"), bd("0"), Discount.none(), five, five, five, five)));
        refused("WEIGHT_INVALID", () -> Pricing.priceRepair(new RepairInput(bd("2.000"), bd("650.00"), null, bd("-0.250"), bd("10300.00"),
                bd("0"), bd("0"), Discount.none(), five, five, five, five)));
    }

    @Test
    void splitInclusiveRefusesNegativeAmount() {
        refused("FIELD_INVALID", () -> Pricing.splitInclusive(bd("-10.00"), bd("3")));
        refused("FIELD_INVALID", () -> Pricing.splitInclusive(bd("10.00"), bd("101")));
    }

    @Test
    void discountNeverMakesATaxGroupNegative() {
        List<Pricing.Component> parts = List.of(new Pricing.Component(bd("100.00"), bd("3")),
                new Pricing.Component(bd("100.00"), bd("5")), new Pricing.Component(bd("100.00"), bd("18")),
                new Pricing.Component(bd("5.00"), bd("0")));
        for (String discount : new String[] {"304.98", "305.00", "150.02", "0.01"}) {
            List<TaxGroup> groups = Pricing.groupTax(parts, bd(discount));
            assertThat(groups).allSatisfy(g -> assertThat(g.taxable().signum()).isGreaterThanOrEqualTo(0));
            BigDecimal sum = groups.stream().map(TaxGroup::taxable).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(sum).isEqualByComparingTo(bd("305.00").subtract(bd(discount)));
        }
        List<Pricing.Component> tiny = List.of(new Pricing.Component(bd("100.00"), bd("3")),
                new Pricing.Component(bd("100.00"), bd("5")), new Pricing.Component(bd("0.01"), bd("0")));
        List<TaxGroup> groups = Pricing.groupTax(tiny, bd("200.01"));
        assertThat(groups).allSatisfy(g -> assertThat(g.taxable().signum()).isGreaterThanOrEqualTo(0));
    }
}
