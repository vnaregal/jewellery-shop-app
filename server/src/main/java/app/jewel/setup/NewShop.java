package app.jewel.setup;

import app.jewel.setup.Carat.Metal;
import app.jewel.setup.internal.CaratStore;
import app.jewel.setup.internal.Category;
import app.jewel.setup.internal.CategoryStore;
import app.jewel.setup.internal.Settings;
import app.jewel.setup.internal.Settings.LimitAction;
import app.jewel.setup.internal.SettingsStore;
import app.jewel.shared.input.GstNumber;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a shop has on its first day. Making charges and wastage are zero and there are no GST rates: only the owner
 * and the CA know them, and the settings say that they are missing.
 */
@Component
public class NewShop {

    /** {@code gstin} may be null. */
    public record Details(String name, String address, String stateCode, String phone, String gstin) {
    }

    private static final String[][] CARATS = {{"24K", "999.0"}, {"22K", "916.0"}, {"18K", "750.0"}};
    private static final String[][] TYPES = {{"Chain", "ಸರ"}, {"Ring", "ಉಂಗುರ"}, {"Necklace", "ಹಾರ"},
            {"Earrings", "ಕಿವಿಯೋಲೆ"}, {"Bangle", "ಬಳೆ"}, {"Pendant", "ಪದಕ"}};
    private static final String JEWELLERY_HSN = "7113";
    private static final String REPAIR_SAC = "998722";
    private static final BigDecimal LEGAL_LIMIT = new BigDecimal("200000.00");

    private final SettingsStore settings;
    private final CaratStore carats;
    private final CategoryStore categories;

    NewShop(SettingsStore settings, CaratStore carats, CategoryStore categories) {
        this.settings = settings;
        this.carats = carats;
        this.categories = categories;
    }

    public void start(JdbcClient tx, UUID tenantId, Details d) {
        String pan = d.gstin() == null ? null : new GstNumber(d.gstin()).pan();
        settings.add(tx, tenantId, new Settings(d.name(), d.address(), d.stateCode(), d.phone(), null, d.gstin(), pan,
                null, List.of(), "INV", 0, 1, REPAIR_SAC, new BigDecimal("0.00"), false, false, false, LEGAL_LIMIT,
                LimitAction.BLOCK, LEGAL_LIMIT, 0));
        int place = 1;
        for (String[] c : CARATS) {
            carats.add(tx, tenantId, new Carat(null, Metal.GOLD, c[0], new BigDecimal(c[1]), place++, true, 0));
        }
        Category none = Category.NEW;
        for (String[] t : TYPES) {
            categories.add(tx, tenantId, new Category(null, t[0], t[1], JEWELLERY_HSN, none.wastageType(),
                    none.wastageValue(), none.makingRate(), none.minMaking(), true, 0));
        }
    }
}
