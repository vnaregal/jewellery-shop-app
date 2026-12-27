package app.jewel.pricing;

import static app.jewel.pricing.PricingItemTest.bd;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PricingOtherTest {

    @Test
    void p3_oldGold() {
        OldGoldResult r = Pricing.priceOldGold(bd("5.200"), bd("0.200"), bd("4"), bd("10000.00"));
        assertThat(r.netWeight().toPlainString()).isEqualTo("5.000");
        assertThat(r.payableWeight().toPlainString()).isEqualTo("4.800");
        assertThat(r.value().toPlainString()).isEqualTo("48000.00");
    }

    @Test
    void p8_inclusiveSplit() {
        InclusiveSplit s = Pricing.splitInclusive(bd("10000.00"), bd("3"));
        assertThat(s.taxable().toPlainString()).isEqualTo("9708.74");
        assertThat(s.cgst().toPlainString()).isEqualTo("145.63");
        assertThat(s.sgst().toPlainString()).isEqualTo("145.63");
    }

    private static RepairInput repair(String intake, String fixed, String perGram, String addedGold) {
        BigDecimal five = bd("5");
        return new RepairInput(bd(intake), fixed == null ? null : bd(fixed), perGram == null ? null : bd(perGram),
                bd(addedGold), bd("10300.00"), bd("0"), bd("0"), Discount.none(), five, five, five, five);
    }

    @Test
    void p9_repair() {
        RepairResult r = Pricing.priceRepair(repair("2.000", "650.00", null, "0.250"));
        assertThat(r.labour().toPlainString()).isEqualTo("650.00");
        assertThat(r.goldValue().toPlainString()).isEqualTo("2575.00");
        assertThat(r.subtotal().toPlainString()).isEqualTo("3225.00");
        assertThat(r.roundedTotal().toPlainString()).isEqualTo("3386.00");
    }

    @Test
    void repairLabourPerGram() {
        RepairResult r = Pricing.priceRepair(repair("4.000", null, "100.00", "0.000"));
        assertThat(r.labour().toPlainString()).isEqualTo("400.00");
    }
}
