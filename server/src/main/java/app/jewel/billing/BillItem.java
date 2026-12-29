package app.jewel.billing;

import app.jewel.jobs.Price;
import java.math.BigDecimal;
import java.util.UUID;

/** One ornament or repair as it goes on a bill. {@code name} is its type. {@code hsn} is null until the owner enters it. */
public record BillItem(UUID itemId, int lineNo, String name, String nameKn, String description, String hsn, String carat,
        BigDecimal fineness, String huid, Price price) {

    @Override
    public String toString() {
        return "BillItem[" + itemId + "]";
    }
}
