package app.jewel.orders.internal;

import app.jewel.shared.error.ApiException;
import java.util.List;

/** Statuses that a list can be filtered by. */
public final class OrderFilters {

    static final List<String> ORDER = List.of("DRAFT", "BOOKED", "IN_PROGRESS", "READY", "DELIVERED", "CANCELLED");
    static final List<String> ITEM = List.of("PENDING", "IN_PROGRESS", "QUALITY_CHECK", "READY", "CANCELLED");

    private OrderFilters() {
    }

    public static String orderStatus(String asked) {
        return oneOf(ORDER, asked);
    }

    public static String itemStatus(String asked) {
        return oneOf(ITEM, asked);
    }

    private static String oneOf(List<String> allowed, String asked) {
        if (asked != null && !allowed.contains(asked)) {
            throw ApiException.invalidField("status");
        }
        return asked;
    }
}
