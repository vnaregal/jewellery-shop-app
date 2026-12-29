package app.jewel.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.pricing.TaxRates;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CalculationsTest extends HttpTest {

    private static final BigDecimal RATE = bd("10000.00");
    private static final TaxRates THREE = TaxRates.uniform(bd("3.00"));

    @Autowired
    Calculations calculations;
    @Autowired
    TenantTx tx;
    private UUID shop;
    private UUID job;

    @BeforeEach
    void aJob() {
        shop = fx.shop();
        job = fx.job(shop, fx.customer(shop), "ORDER");
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    /** The chain of the SRS: 0.500 g of stones worth 2000, 8% wastage, making 500. */
    private static PriceInput chain(String gross) {
        return new PriceInput(bd(gross), bd("0.500"), bd("0.000"), "PERCENT", bd("8.000"), bd("500.00"), bd("0.00"),
                bd("2000.00"), List.of(), bd("0.00"), bd("0.00"), null, bd("0.00"));
    }

    private Price saved(Price price) {
        return tx.run(shop, c -> calculations.save(c, shop, job, "FINAL", price, fx.owner(shop)));
    }

    private Price read(UUID id) {
        return tx.run(shop, c -> calculations.find(c, List.of(id))).get(id);
    }

    @Test
    void srsExample() {
        Price p = calculations.price(chain("10.900"), null, RATE, THREE, "Heavier");
        assertThat(p.id()).isNull();
        Price saved = saved(p);
        assertThat(read(saved.id())).isEqualTo(saved);
        assertThat(saved.result().subtotal()).isEqualTo(bd("119936.00"));
        assertThat(calculations.total(List.of(saved))).isEqualTo(bd("123534.00"));
        assertThat(calculations.total(List.of())).isEqualTo(bd("0.00"));
    }

    @Test
    void everyDetailSurvives() {
        List<Stone> stones = List.of(new Stone("Ruby", 12, bd("0.400"), "GRAM", bd("1500.00")),
                new Stone("Diamond", null, null, "CARAT", bd("500.00")));
        PriceInput in = new PriceInput(bd("1.000"), bd("0.400"), bd("0.100"), "GRAMS", bd("0.050"), bd("500.00"),
                bd("800.00"), bd("2000.00"), stones, bd("53.00"), bd("10.00"), "PERCENT", bd("2.50"));
        TaxRates mixed = new TaxRates(bd("3.00"), bd("5.00"), bd("10.00"), bd("18.00"), bd("0.00"));
        Price saved = saved(calculations.price(in, null, RATE, mixed, null));
        Price read = read(saved.id());
        assertThat(read).isEqualTo(saved);
        assertThat(read.input().stones()).isEqualTo(stones);
        assertThat(read.result().minimumUsed()).isTrue();
        assertThat(read.result().taxGroups()).hasSize(5);
        assertThat(read.same(saved)).isTrue();
    }

    @Test
    void sameIsAboutThePriceOnly() {
        Price a = calculations.price(chain("10.900"), null, RATE, THREE, null);
        assertThat(a.same(calculations.price(chain("10.900"), UUID.randomUUID(), RATE, THREE, "Other"))).isTrue();
        assertThat(a.same(calculations.price(chain("10.901"), null, RATE, THREE, null))).isFalse();
        assertThat(a.same(calculations.price(chain("10.900"), null, bd("10001.00"), THREE, null))).isFalse();
        assertThat(a.same(calculations.price(chain("10.900"), null, RATE, TaxRates.NONE, null))).isFalse();
    }

    private static void refused(Runnable work, int status, String code) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status() + e.code()).isEqualTo(status + code));
    }

    @Test
    void tooLarge() {
        refused(() -> calculations.price(chain("999999999.999"), null, bd("999999999999.99"), THREE, null), 400, "FIELD_INVALID");
        Price big = calculations.price(chain("60000000.000"), null, RATE, THREE, null);
        refused(() -> calculations.total(List.of(big, big)), 400, "FIELD_INVALID");
    }

    @Test
    void pricingErrors() {
        refused(() -> calculations.price(chain("0.500"), null, RATE, THREE, null), 400, "WEIGHT_INVALID");
        PriceInput p = chain("10.900");
        PriceInput free = new PriceInput(p.gross(), p.stoneWeight(), p.otherWeight(), p.wastageType(), p.wastageValue(),
                p.makingRate(), p.minMaking(), p.stoneValue(), p.stones(), p.hallmark(), p.other(), "AMOUNT",
                bd("9999999.00"));
        refused(() -> calculations.price(free, null, RATE, THREE, null), 422, "DISCOUNT_TOO_HIGH");
    }

    @Test
    void nothingReadableInALog() {
        assertThat(calculations.price(chain("10.900"), null, RATE, THREE, "Secret reason").toString())
                .isEqualTo("Price[null]");
    }
}
