package app.jewel.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.pricing.TaxRates;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ItemTaxTest extends HttpTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 20);

    @Autowired
    ItemTax tax;
    @Autowired
    TenantTx tx;
    private UUID shop;

    @BeforeEach
    void aShop() {
        shop = fx.shop();
    }

    private void registered() {
        db.sql("update shop_settings set gstin = '29ABCDE1234F1ZW' where tenant_id = :t").param("t", shop).update();
    }

    private void rate(String component, String rate, LocalDate from) {
        db.sql("insert into tax_rule (tenant_id, work_type, component, gst_rate, effective_from) "
                + "values (:t, 'JEWELLERY', :c, :r, :from)").param("t", shop).param("c", component)
                .param("r", new BigDecimal(rate)).param("from", from).update();
    }

    private void allRates() {
        rate("METAL", "3", TODAY);
        rate("MAKING", "5", TODAY);
        rate("STONE", "3", TODAY);
        rate("HALLMARK", "18", TODAY);
        rate("OTHER", "0", TODAY);
    }

    private TaxRates today() {
        return tx.run(shop, c -> tax.jewellery(c, TODAY));
    }

    private void missing() {
        assertThatThrownBy(this::today).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(409);
            assertThat(e.code()).isEqualTo("GST_RATES_MISSING");
        });
    }

    @Test
    void noGstNumberMeansNoGst() {
        assertThat(today()).isEqualTo(TaxRates.NONE);
        allRates();
        assertThat(today()).isEqualTo(TaxRates.NONE);
    }

    @Test
    void theRatesOfTheDay() {
        registered();
        allRates();
        rate("METAL", "4", TODAY.plusDays(1));
        assertThat(today()).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(new TaxRates(new BigDecimal("3"), new BigDecimal("5"), new BigDecimal("3"),
                        new BigDecimal("18"), BigDecimal.ZERO));
    }

    @Test
    void everyPartNeedsARate() {
        registered();
        missing();
        rate("METAL", "3", TODAY);
        rate("MAKING", "3", TODAY);
        rate("STONE", "3", TODAY);
        rate("HALLMARK", "3", TODAY);
        missing();
        rate("OTHER", "3", TODAY.plusDays(1));
        missing(); // a rate from tomorrow does not count today
        rate("OTHER", "3", TODAY);
        assertThat(today().other()).isEqualByComparingTo("3");
    }
}
