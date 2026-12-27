package app.jewel.setup;

import java.math.BigDecimal;
import java.util.UUID;

/** A purity the shop uses. Rates and old work point at it, so its metal and code never change. */
public record Carat(UUID id, Metal metal, String code, BigDecimal fineness, int sortOrder, boolean active, int version) {

    public enum Metal { GOLD, SILVER, PLATINUM }
}
