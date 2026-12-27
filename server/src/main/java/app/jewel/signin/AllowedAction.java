package app.jewel.signin;

import app.jewel.shared.access.Role;
import java.util.EnumSet;
import java.util.Set;

/** What the app may show this person. The server checks the role again on every call. */
public enum AllowedAction {

    CREATE_WORK, ENTER_RATES, RECORD_PAYMENTS, ISSUE_BILLS, UPDATE_PROGRESS, VIEW_PRICES, GIVE_DISCOUNT, CHANGE_CHARGES,
    APPROVE, CHANGE_OLD_GOLD_RATE, MANAGE_SHOP, VIEW_REPORTS, MANAGE_PLATFORM;

    /** The owner's settings for staff. */
    public record StaffRules(boolean discount, boolean rates, boolean reports, boolean charges) {

        /** For a shop that is not set up yet. */
        public static final StaffRules NONE = new StaffRules(false, false, false, false);
    }

    static Set<AllowedAction> of(Role role, StaffRules rules) {
        return switch (role) {
            case OWNER -> EnumSet.complementOf(EnumSet.of(MANAGE_PLATFORM));
            case GOLDSMITH -> EnumSet.of(UPDATE_PROGRESS);
            case PLATFORM_ADMIN -> EnumSet.of(MANAGE_PLATFORM);
            case STAFF -> {
                Set<AllowedAction> s =
                        EnumSet.of(CREATE_WORK, RECORD_PAYMENTS, ISSUE_BILLS, UPDATE_PROGRESS, VIEW_PRICES);
                if (rules.discount()) {
                    s.add(GIVE_DISCOUNT);
                }
                if (rules.rates()) {
                    s.add(ENTER_RATES);
                }
                if (rules.reports()) {
                    s.add(VIEW_REPORTS);
                }
                if (rules.charges()) {
                    s.add(CHANGE_CHARGES);
                }
                yield s;
            }
        };
    }
}
