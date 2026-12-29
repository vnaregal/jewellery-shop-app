package app.jewel.setup;

import app.jewel.pricing.TaxRates;
import app.jewel.setup.TaxRules.Part;
import app.jewel.setup.internal.SettingsStore;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The GST rates of a day, as the price calculation needs them. Call it inside the shop's own transaction. */
@Component
public class ItemTax {

    private static final List<Part> PARTS = List.of(Part.JEWELLERY_METAL, Part.JEWELLERY_MAKING, Part.JEWELLERY_STONE,
            Part.JEWELLERY_HALLMARK, Part.JEWELLERY_OTHER);

    private final TaxRules rules;
    private final SettingsStore settings;

    ItemTax(TaxRules rules, SettingsStore settings) {
        this.rules = rules;
        this.settings = settings;
    }

    /** A shop without a GST number charges none (FR-PRICE-11). A registered one must have set every part. */
    public TaxRates jewellery(JdbcClient tx, LocalDate day) {
        if (settings.read(tx).orElseThrow(ApiException::notFound).gstin() == null) {
            return TaxRates.NONE;
        }
        Map<Part, BigDecimal> rates = rules.inForce(tx, day);
        if (!rates.keySet().containsAll(PARTS)) {
            throw new ApiException(409, "GST_RATES_MISSING");
        }
        return new TaxRates(rates.get(Part.JEWELLERY_METAL), rates.get(Part.JEWELLERY_MAKING),
                rates.get(Part.JEWELLERY_STONE), rates.get(Part.JEWELLERY_HALLMARK), rates.get(Part.JEWELLERY_OTHER));
    }
}
