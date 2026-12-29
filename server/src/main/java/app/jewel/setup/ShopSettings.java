package app.jewel.setup;

import app.jewel.setup.internal.Settings;
import app.jewel.setup.internal.SettingsStore;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.GstNumber;
import app.jewel.shared.input.Warning;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The settings other modules need. Call these inside the shop's own transaction. */
@Component
public class ShopSettings {

    /** The shop as a bill shows it. {@code gstin}, {@code pan}, {@code upiId} and {@code email} may be null. */
    public record BillShop(String legalName, String address, String stateCode, String phone, String email, String gstin,
            String pan, String upiId, List<String> billTerms, String billPrefix, int dueDays, int cancelDays) {
        @Override
        public String toString() {
            return "BillShop[" + billPrefix + "]";
        }
    }

    /** {@code cashWarnOnly}: staff may go on after a warning. */
    public record MoneyLimits(BigDecimal cash, boolean cashWarnOnly, BigDecimal pan) {
    }

    private final SettingsStore store;

    ShopSettings(SettingsStore store) {
        this.store = store;
    }

    /**
     * Keeps the settings as they are until the end of this transaction. Without it, a GST number removed while a bill is
     * made could reach the title of the bill and not its tax.
     */
    public void hold(JdbcClient tx) {
        store.hold(tx);
    }

    public BillShop forBill(JdbcClient tx) {
        Settings s = store.read(tx).orElseThrow(ApiException::notFound);
        return new BillShop(s.legalName(), s.address(), s.stateCode(), s.phone(), s.email(), s.gstin(), s.pan(), s.upiId(),
                s.billTerms(), s.billPrefix(), s.dueDays(), s.invoiceCancelDays());
    }

    public MoneyLimits limits(JdbcClient tx) {
        Settings s = store.read(tx).orElseThrow(ApiException::notFound);
        return new MoneyLimits(s.cashLimit(), s.cashLimitAction() == Settings.LimitAction.WARN, s.panLimit());
    }

    public String stateCode(JdbcClient tx) {
        return store.read(tx).orElseThrow(ApiException::notFound).stateCode();
    }

    public boolean staffCanEnterRates(JdbcClient tx) {
        return store.read(tx).orElseThrow(ApiException::notFound).staffCanEnterRates();
    }

    /** The most that staff may take off one order, repair or sale. */
    public BigDecimal staffDiscountLimit(JdbcClient tx) {
        return store.read(tx).orElseThrow(ApiException::notFound).staffDiscountLimit();
    }

    public boolean staffCanChangeCharges(JdbcClient tx) {
        return store.read(tx).orElseThrow(ApiException::notFound).staffCanChangeCharges();
    }

    /** A number that looks mistyped, or belongs to another state, is saved but pointed out (FR-SHP-08). */
    public static List<Warning> gstWarnings(String gstin, String stateCode) {
        List<Warning> out = new ArrayList<>();
        if (gstin != null) {
            GstNumber number = new GstNumber(gstin);
            if (!number.checkCharacterRight() || !number.stateCode().equals(stateCode)) {
                out.add(new Warning("GSTIN_CHECK", "gstin"));
            }
        }
        return out;
    }
}
