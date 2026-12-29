package app.jewel.orders.internal;

import app.jewel.jobs.PriceInput;
import app.jewel.setup.ShopSettings;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Who may change the usual charges and give a discount (LLD 6.3). */
@Component
public class ChargeRules {

    private final ShopSettings settings;

    ChargeRules(ShopSettings settings) {
        this.settings = settings;
    }

    /** Returns whether the charges differ from the usual ones. */
    public boolean checkCharges(JdbcClient tx, Role role, Charges usual, PriceInput next, String reason) {
        if (usual.equals(Charges.of(next))) {
            return false;
        }
        if (role != Role.OWNER && !settings.staffCanChangeCharges(tx)) {
            throw new ApiException(403, "OWNER_ONLY");
        }
        if (reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        return true;
    }

    /**
     * {@code before} and {@code after} are the discount of the whole order in rupees. A larger discount that the owner
     * gave stays when staff change something else, also when a heavier item makes it grow.
     */
    public void checkDiscount(JdbcClient tx, Role role, BigDecimal before, BigDecimal after, boolean discountTyped) {
        if (role == Role.OWNER) {
            return;
        }
        BigDecimal limit = settings.staffDiscountLimit(tx);
        if (after.compareTo(limit) > 0 && (discountTyped || before.compareTo(limit) <= 0)) {
            throw new ApiException(403, "DISCOUNT_LIMIT", Map.of("limit", limit));
        }
    }
}
