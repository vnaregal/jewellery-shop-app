package app.jewel.pricing;

import static app.jewel.pricing.PricingItemTest.bd;
import static app.jewel.pricing.PricingItemTest.p2;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PricingInvoiceTest {

    @Test
    void p7_mixedGroups() {
        ItemInput base = p2();
        ItemInput in = new ItemInput(base.grossWeight(), base.stoneWeight(), base.otherWeight(), base.wastage(),
                base.rate(), base.makingRate(), base.minMaking(), base.stoneValue(), bd("53.00"), bd("0"),
                new Discount(Discount.Kind.AMOUNT, bd("1000.00")),
                new TaxRates(bd("3"), bd("5"), bd("3"), bd("18"), bd("0")));
        ItemResult r = Pricing.priceItem(in);

        assertThat(r.subtotal().toPlainString()).isEqualTo("118989.00");
        assertThat(r.taxGroups()).hasSize(3);
        BigDecimal taxableSum = r.taxGroups().stream().map(TaxGroup::taxable).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(taxableSum.toPlainString()).isEqualTo("118989.00");
        assertThat(r.total().toPlainString()).isEqualTo("122677.94");
    }

    @Test
    void p2_invoiceRounding() {
        InvoiceTotals t = Pricing.invoiceTotals(List.of(Pricing.priceItem(p2())));
        assertThat(t.taxable().toPlainString()).isEqualTo("119936.00");
        assertThat(t.cgst().toPlainString()).isEqualTo("1799.04");
        assertThat(t.sgst().toPlainString()).isEqualTo("1799.04");
        assertThat(t.roundOff().toPlainString()).isEqualTo("-0.08");
        assertThat(t.total().toPlainString()).isEqualTo("123534.00");
    }

    @Test
    void twoItemsRoundOnce() {
        ItemResult one = Pricing.priceItem(p2());
        InvoiceTotals t = Pricing.invoiceTotals(List.of(one, one));
        assertThat(t.roundOff().toPlainString()).isEqualTo("-0.16");
        assertThat(t.total().toPlainString()).isEqualTo("247068.00");
    }

    @Test
    void roundOffHalfUp() {
        ItemResult half = new ItemResult(bd("1.000"), bd("0.000"), bd("100.50"), bd("0.00"), bd("0.00"), false,
                bd("0.00"), bd("0.00"), bd("100.50"), List.of(), bd("0.00"), bd("0.00"), bd("100.50"));
        InvoiceTotals t = Pricing.invoiceTotals(List.of(half));
        assertThat(t.total().toPlainString()).isEqualTo("101.00");
        assertThat(t.roundOff().toPlainString()).isEqualTo("0.50");
    }
}
