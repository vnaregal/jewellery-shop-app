package app.jewel.pricing;

import java.math.BigDecimal;

public record Wastage(Kind kind, BigDecimal value) {

    public enum Kind { PERCENT, GRAMS }
}
