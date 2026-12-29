package app.jewel.orders.internal;

import app.jewel.jobs.PriceInput;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import java.math.BigDecimal;

/** The charges that an ornament type fills in. Any other value needs a reason (FR-PRICE-09). */
public record Charges(String wastageType, BigDecimal wastageValue, BigDecimal makingRate, BigDecimal minMaking) {

    static final Charges NONE = new Charges("PERCENT", new BigDecimal("0.000"), new BigDecimal("0.00"),
            new BigDecimal("0.00"));

    static Charges of(OrnamentType t) {
        return new Charges(t.wastageType(), t.wastageValue(), t.makingRate(), t.minMaking());
    }

    static Charges of(PriceInput p) {
        return new Charges(p.wastageType(), p.wastageValue(), p.makingRate(), p.minMaking());
    }
}
