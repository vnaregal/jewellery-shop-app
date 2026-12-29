package app.jewel.jobs;

import java.math.BigDecimal;

/** {@code weightUnit} is GRAM, or CARAT for the weight of a gem (0.200 g). {@code pieces} and {@code weight} may be null. */
public record Stone(String name, Integer pieces, BigDecimal weight, String weightUnit, BigDecimal value) {
}
