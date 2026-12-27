package app.jewel.testsupport;

import java.util.List;

/** The table lists from LLD 3 (38 tables: 9 platform without RLS, 29 shop tables with RLS). */
public final class Schema {

    public static final List<String> PLATFORM_TABLES = List.of(
            "tenant", "plan", "subscription", "platform_audit", "app_user", "device", "session", "otp_request",
            "sign_in_log");

    public static final List<String> SHOP_TABLES = List.of(
            "membership", "shop_settings", "carat", "category", "tax_rule", "daily_rate", "number_series",
            "customer", "job", "price_calculation", "stone_line", "order_item", "estimate_version", "repair",
            "repair_material", "sale_item", "assignment", "progress_event", "delivery",
            "invoice", "invoice_line", "credit_note", "credit_note_line", "payment", "old_gold",
            "attachment", "issued_document", "audit_log", "request_key");

    private Schema() {
    }
}
