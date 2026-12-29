package app.jewel.orders.internal;

import app.jewel.shared.access.Role;
import java.util.List;

/** The allowed steps of orders and items (LLD 7, figure 3). */
final class Steps {

    private Steps() {
    }

    /** Whether this person may take an item from one status to another. A goldsmith must also have the item. */
    static boolean item(String from, String to, Role role) {
        boolean goldsmith = role == Role.GOLDSMITH;
        return switch (from + ">" + to) {
            case "PENDING>IN_PROGRESS", "IN_PROGRESS>QUALITY_CHECK" -> goldsmith || staff(role);
            case "QUALITY_CHECK>IN_PROGRESS", "QUALITY_CHECK>READY", "READY>READY" -> staff(role);
            case "PENDING>CANCELLED", "IN_PROGRESS>CANCELLED", "QUALITY_CHECK>CANCELLED", "READY>CANCELLED" -> staff(role);
            default -> false;
        };
    }

    private static boolean staff(Role role) {
        return role == Role.OWNER || role == Role.STAFF;
    }

    /** The status of a booked order that has items with these statuses. */
    static String orderAfter(List<String> itemStatuses, String now) {
        List<String> active = itemStatuses.stream().filter(s -> !s.equals("CANCELLED")).toList();
        if (active.stream().allMatch(s -> s.equals("READY"))) {
            return "READY";
        }
        boolean started = active.stream().anyMatch(s -> !s.equals("PENDING"));
        return started || now.equals("READY") ? "IN_PROGRESS" : now;
    }
}
