package app.jewel.orders.internal;

import app.jewel.jobs.Price;
import app.jewel.jobs.PriceInput;
import app.jewel.jobs.Stone;
import app.jewel.pricing.ItemResult;
import java.math.BigDecimal;
import java.util.List;

/**
 * A price as owner and staff see it (LLD 8.9). {@code wastageInput} and {@code discountInput} are what was entered;
 * {@code wastageValue} and {@code discount} are rupees.
 */
public record PriceView(BigDecimal rate, BigDecimal grossWeight, BigDecimal stoneWeight, BigDecimal otherWeight,
        BigDecimal netWeight, String wastageType, BigDecimal wastageInput, BigDecimal wastageWeight, BigDecimal metalValue,
        BigDecimal wastageValue, BigDecimal makingRate, BigDecimal minMaking, BigDecimal makingCharge, boolean minimumUsed,
        BigDecimal stoneValue, List<Stone> stones, BigDecimal hallmarkCharge, BigDecimal otherCharge, String discountType,
        BigDecimal discountInput, BigDecimal discount, BigDecimal subtotal, List<Tax> taxGroups, BigDecimal cgst,
        BigDecimal sgst, BigDecimal total) {

    public record Tax(BigDecimal rate, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst) {
    }

    public static PriceView of(Price p) {
        PriceInput in = p.input();
        ItemResult r = p.result();
        return new PriceView(p.rate(), in.gross(), in.stoneWeight(), in.otherWeight(), r.netWeight(), in.wastageType(),
                in.wastageValue(), r.wastageWeight(), r.metalValue(), r.wastageValue(), in.makingRate(), in.minMaking(),
                r.makingCharge(), r.minimumUsed(), r.stoneValue(), in.stones(), in.hallmark(), in.other(),
                in.discountType(), in.discountValue(), r.discount(), r.subtotal(),
                r.taxGroups().stream().map(g -> new Tax(g.rate().setScale(2), g.taxable(), g.cgst(), g.sgst())).toList(),
                r.cgst(), r.sgst(), r.total());
    }
}
