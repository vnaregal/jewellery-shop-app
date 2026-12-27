package app.jewel.pricing;

import java.math.BigDecimal;

/** Labour is {@code labourFixed} if given, otherwise {@code intakeWeight x labourPerGram}. */
public record RepairInput(
        BigDecimal intakeWeight,
        BigDecimal labourFixed,
        BigDecimal labourPerGram,
        BigDecimal addedGoldWeight,
        BigDecimal goldRate,
        BigDecimal parts,
        BigDecimal other,
        Discount discount,
        BigDecimal gstLabour,
        BigDecimal gstMetal,
        BigDecimal gstParts,
        BigDecimal gstOther) {
}
