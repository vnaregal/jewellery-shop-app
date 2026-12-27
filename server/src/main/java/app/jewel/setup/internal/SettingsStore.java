package app.jewel.setup.internal;

import app.jewel.setup.internal.Settings.LimitAction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class SettingsStore {

    /** JEWELLERY has five parts with a GST rate and REPAIR has four. */
    private static final int TAXED_PARTS = 9;

    public Optional<Settings> read(JdbcClient tx) {
        return tx.sql("select * from shop_settings").query(SettingsStore::row).optional();
    }

    private static Settings row(ResultSet r, int n) throws SQLException {
        return new Settings(r.getString("legal_name"), r.getString("address"), r.getString("state_code"),
                r.getString("phone"), r.getString("email"), r.getString("gstin"), r.getString("pan"),
                r.getString("upi_id"), List.of((String[]) r.getArray("bill_terms").getArray()),
                r.getString("bill_prefix"), r.getInt("due_days"), r.getInt("invoice_cancel_days"),
                r.getString("repair_sac"), r.getBigDecimal("staff_discount_limit"),
                r.getBoolean("staff_can_enter_rates"), r.getBoolean("staff_can_view_reports"),
                r.getBoolean("staff_can_change_charges"), r.getBigDecimal("cash_limit"),
                LimitAction.valueOf(r.getString("cash_limit_action")), r.getBigDecimal("pan_limit"),
                r.getInt("version"));
    }

    public void add(JdbcClient tx, UUID tenantId, Settings s) {
        values(tx.sql("""
                insert into shop_settings (tenant_id, legal_name, address, state_code, phone, email, gstin, pan, upi_id,
                    bill_terms, bill_prefix, due_days, invoice_cancel_days, repair_sac, staff_discount_limit,
                    staff_can_enter_rates, staff_can_view_reports, staff_can_change_charges, cash_limit,
                    cash_limit_action, pan_limit)
                values (:t, :legalName, :address, :stateCode, :phone, :email, :gstin, :pan, :upiId,
                    :billTerms, :billPrefix, :dueDays, :invoiceCancelDays, :repairSac, :staffDiscountLimit,
                    :staffCanEnterRates, :staffCanViewReports, :staffCanChangeCharges, :cashLimit,
                    :cashLimitAction, :panLimit)
                """).param("t", tenantId), s).update();
    }

    /** False when someone else changed the settings after {@code s.version()} was read. */
    public boolean change(JdbcClient tx, Settings s) {
        return values(tx.sql("""
                update shop_settings set legal_name = :legalName, address = :address, state_code = :stateCode,
                    phone = :phone, email = :email, gstin = :gstin, pan = :pan, upi_id = :upiId,
                    bill_terms = :billTerms, bill_prefix = :billPrefix, due_days = :dueDays,
                    invoice_cancel_days = :invoiceCancelDays, repair_sac = :repairSac,
                    staff_discount_limit = :staffDiscountLimit, staff_can_enter_rates = :staffCanEnterRates,
                    staff_can_view_reports = :staffCanViewReports, staff_can_change_charges = :staffCanChangeCharges,
                    cash_limit = :cashLimit, cash_limit_action = :cashLimitAction, pan_limit = :panLimit,
                    version = version + 1
                where version = :version
                """).param("version", s.version()), s).update() == 1;
    }

    private static JdbcClient.StatementSpec values(JdbcClient.StatementSpec sql, Settings s) {
        return sql.param("legalName", s.legalName()).param("address", s.address()).param("stateCode", s.stateCode())
                .param("phone", s.phone()).param("email", s.email()).param("gstin", s.gstin()).param("pan", s.pan())
                .param("upiId", s.upiId()).param("billTerms", s.billTerms().toArray(String[]::new))
                .param("billPrefix", s.billPrefix()).param("dueDays", s.dueDays())
                .param("invoiceCancelDays", s.invoiceCancelDays()).param("repairSac", s.repairSac())
                .param("staffDiscountLimit", s.staffDiscountLimit()).param("staffCanEnterRates", s.staffCanEnterRates())
                .param("staffCanViewReports", s.staffCanViewReports())
                .param("staffCanChangeCharges", s.staffCanChangeCharges()).param("cashLimit", s.cashLimit())
                .param("cashLimitAction", s.cashLimitAction().name()).param("panLimit", s.panLimit());
    }

    /** What the owner still has to fill in before the shop can bill correctly. */
    public List<String> missing(JdbcClient tx, Settings s, LocalDate today) {
        boolean registered = s.gstin() != null;
        List<String> out = new ArrayList<>();
        if (registered && tx.sql("select count(distinct (work_type, component)) from tax_rule where effective_from <= :d")
                .param("d", today).query(Integer.class).single() < TAXED_PARTS) {
            out.add("GST_RATES");
        }
        if (exists(tx, "making_rate = 0 and min_making = 0")) {
            out.add("MAKING_CHARGES");
        }
        if (registered && exists(tx, "hsn is null")) {
            out.add("HSN");
        }
        if (registered && s.repairSac() == null) {
            out.add("REPAIR_SAC");
        }
        return out;
    }

    private static boolean exists(JdbcClient tx, String condition) {
        return tx.sql("select exists (select 1 from category where active and " + condition + ")")
                .query(Boolean.class).single();
    }
}
