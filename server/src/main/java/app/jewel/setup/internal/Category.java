package app.jewel.setup.internal;

import java.math.BigDecimal;
import java.util.UUID;

/** A kind of ornament and its usual charges. */
public record Category(UUID id, String nameEn, String nameKn, String hsn, WastageType wastageType,
        BigDecimal wastageValue, BigDecimal makingRate, BigDecimal minMaking, boolean active, int version) {

    public enum WastageType { PERCENT, GRAMS }

    private static final BigDecimal NO_MONEY = new BigDecimal("0.00");

    /** Before the owner has filled in anything. */
    public static final Category NEW = new Category(null, null, null, null, WastageType.PERCENT,
            new BigDecimal("0.000"), NO_MONEY, NO_MONEY, true, 0);
}
