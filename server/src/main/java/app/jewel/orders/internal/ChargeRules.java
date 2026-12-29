package app.jewel.orders.internal;

import app.jewel.jobs.PriceInput;
import app.jewel.setup.ShopSettings;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.util.List;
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

    /** What is taken off one item, in rupees, and whether the owner gave it. */
    record Discount(BigDecimal amount, boolean owners) {
    }

    /**
     * Whether the discount of an item is the owner's after this change. It stays so when staff change something else or
     * make it smaller. A staff discount becomes the owner's only when the owner sets another one.
     * {@code now} is null for a new item.
     */
    static boolean owners(Role role, PriceInput now, boolean ownersNow, PriceInput next) {
        if (next.discountType() == null) {
            return false;
        }
        boolean sameType = now != null && next.discountType().equals(now.discountType());
        int change = sameType ? next.discountValue().compareTo(now.discountValue()) : 1;
        return role == Role.OWNER && change != 0 || ownersNow && change <= 0;
    }

    /** The same for something that is not saved, such as a preview. */
    public void checkDiscount(JdbcClient tx, Role role, BigDecimal discount) {
        checkDiscount(tx, role, List.of(), List.of(new Discount(discount, false)), true);
    }

    /**
     * {@code before} and {@code after} are the discounts of the whole order. Those that staff gave may not grow above
     * the limit, also when only a weight or rate changes. And staff may not add to an order that is above it already.
     */
    void checkDiscount(JdbcClient tx, Role role, List<Discount> before, List<Discount> after, boolean discountTyped) {
        if (role == Role.OWNER) {
            return;
        }
        BigDecimal limit = settings.staffDiscountLimit(tx);
        boolean staffAbove = grewAbove(limit, sum(before, false), sum(after, false));
        if (staffAbove || discountTyped && grewAbove(limit, sum(before, true), sum(after, true))) {
            throw new ApiException(403, "DISCOUNT_LIMIT", Map.of("limit", limit));
        }
    }

    private static boolean grewAbove(BigDecimal limit, BigDecimal before, BigDecimal after) {
        return after.compareTo(limit) > 0 && after.compareTo(before) > 0;
    }

    private static BigDecimal sum(List<Discount> discounts, boolean alsoOwners) {
        return discounts.stream().filter(d -> alsoOwners || !d.owners()).map(Discount::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
