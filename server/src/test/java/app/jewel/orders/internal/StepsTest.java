package app.jewel.orders.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.access.Role;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The table in section 5 of the orders design. */
class StepsTest {

    private static final List<String> ALL = List.of("PENDING", "IN_PROGRESS", "QUALITY_CHECK", "READY", "CANCELLED");
    private static final Set<Role> SHOP = Set.of(Role.OWNER, Role.STAFF);
    private static final Set<Role> WORKERS = Set.of(Role.OWNER, Role.STAFF, Role.GOLDSMITH);

    private static final Map<String, Set<Role>> ALLOWED = Map.of(
            "PENDING IN_PROGRESS", WORKERS,
            "IN_PROGRESS QUALITY_CHECK", WORKERS,
            "QUALITY_CHECK IN_PROGRESS", SHOP,
            "QUALITY_CHECK READY", SHOP,
            "READY READY", SHOP,
            "PENDING CANCELLED", SHOP,
            "IN_PROGRESS CANCELLED", SHOP,
            "QUALITY_CHECK CANCELLED", SHOP,
            "READY CANCELLED", SHOP);

    @Test
    void everyStepForEveryRole() {
        for (String from : ALL) {
            for (String to : ALL) {
                for (Role role : Role.values()) {
                    assertThat(Steps.item(from, to, role)).as(from + " to " + to + " by " + role)
                            .isEqualTo(ALLOWED.getOrDefault(from + " " + to, Set.of()).contains(role));
                }
            }
        }
    }

    private static void after(String now, String next, String... items) {
        assertThat(Steps.orderAfter(List.of(items), now)).as(now + " with " + List.of(items)).isEqualTo(next);
    }

    @Test
    void theOrderFollowsItsItems() {
        after("BOOKED", "BOOKED", "PENDING", "PENDING");
        after("BOOKED", "BOOKED", "PENDING", "CANCELLED");
        after("BOOKED", "IN_PROGRESS", "PENDING", "IN_PROGRESS");
        after("IN_PROGRESS", "IN_PROGRESS", "READY", "PENDING");
        after("IN_PROGRESS", "IN_PROGRESS", "PENDING", "CANCELLED"); // the started one was cancelled
        after("IN_PROGRESS", "READY", "READY", "READY");
        after("IN_PROGRESS", "READY", "READY", "CANCELLED");
        after("READY", "READY", "READY");
        after("READY", "IN_PROGRESS", "READY", "PENDING");
    }
}
