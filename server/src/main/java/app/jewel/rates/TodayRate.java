package app.jewel.rates;

import java.math.BigDecimal;
import java.util.UUID;

/** Today's rate per gram, and the entry it comes from. */
public record TodayRate(UUID id, BigDecimal rate) {
}
