package app.jewel.setup;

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

    private final SettingsStore store;

    ShopSettings(SettingsStore store) {
        this.store = store;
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
