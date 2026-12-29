package app.jewel.jobs;

import app.jewel.jobs.internal.CalculationStore;
import app.jewel.pricing.Discount;
import app.jewel.pricing.ItemInput;
import app.jewel.pricing.ItemResult;
import app.jewel.pricing.Pricing;
import app.jewel.pricing.PricingException;
import app.jewel.pricing.TaxRates;
import app.jewel.pricing.Wastage;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Works out prices and keeps every one that was used. A saved calculation is never changed. */
@Component
public class Calculations {

    /** What the columns can hold. */
    private static final BigDecimal MOST_MONEY = new BigDecimal("999999999999.99");
    private static final BigDecimal MOST_WEIGHT = new BigDecimal("999999999.999");

    private final CalculationStore store;
    private final Clock clock;

    Calculations(CalculationStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Saves nothing. */
    public Price price(PriceInput in, UUID rateId, BigDecimal rate, TaxRates tax, String changeReason) {
        ItemResult r;
        try {
            r = Pricing.priceItem(new ItemInput(in.gross(), in.stoneWeight(), in.otherWeight(),
                    new Wastage(Wastage.Kind.valueOf(in.wastageType()), in.wastageValue()), rate, in.makingRate(),
                    in.minMaking(), in.stoneValue(), in.hallmark(), in.other(), discount(in), tax));
        } catch (PricingException e) {
            throw new ApiException(e.code().equals("DISCOUNT_TOO_HIGH") ? 422 : 400, e.code());
        }
        if (r.wastageWeight().compareTo(MOST_WEIGHT) > 0 || Stream.of(r.metalValue(), r.wastageValue(), r.makingCharge(),
                r.stoneValue(), r.subtotal().add(r.discount()), r.total()).anyMatch(v -> v.compareTo(MOST_MONEY) > 0)) {
            throw ApiException.invalidField("total");
        }
        return new Price(null, rateId, rate, in, r, changeReason);
    }

    private static Discount discount(PriceInput in) {
        return in.discountType() == null ? Discount.none()
                : new Discount(Discount.Kind.valueOf(in.discountType()), in.discountValue());
    }

    /** {@code purpose} is ESTIMATE or FINAL. */
    public Price save(JdbcClient tx, UUID tenantId, UUID jobId, String purpose, Price p, UUID memberId) {
        UUID id = store.add(tx, tenantId, jobId, purpose, p, memberId, clock.instant());
        return new Price(id, p.rateId(), p.rate(), p.input(), p.result(), p.changeReason());
    }

    public Map<UUID, Price> find(JdbcClient tx, Collection<UUID> ids) {
        return store.find(tx, ids);
    }

    /** The items together, rounded to the rupee. */
    public BigDecimal total(List<Price> prices) {
        BigDecimal total = Pricing.invoiceTotals(prices.stream().map(Price::result).toList()).total();
        if (total.compareTo(MOST_MONEY) > 0) {
            throw ApiException.invalidField("total");
        }
        return total;
    }
}
