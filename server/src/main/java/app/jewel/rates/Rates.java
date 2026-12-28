package app.jewel.rates;

import app.jewel.rates.internal.RateStore;
import app.jewel.setup.Carat;
import app.jewel.setup.Carats;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.time.ShopDay;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Today's rates, for the modules that price work. Call it inside the shop's own transaction. */
@Component
public class Rates {

    private final RateStore store;
    private final Carats carats;
    private final ShopDay days;

    Rates(RateStore store, Carats carats, ShopDay days) {
        this.store = store;
        this.carats = carats;
        this.days = days;
    }

    /** Refuses with RATE_MISSING when nobody has entered a rate today. An earlier day's rate is never used. */
    public TodayRate today(JdbcClient tx, UUID tenantId, UUID caratId) {
        Carat carat = carats.find(tx, caratId).orElseThrow(ApiException::notFound);
        LocalDate today = days.today(tx, tenantId);
        return store.onDay(tx, caratId, today).map(e -> new TodayRate(e.id(), e.rate())).orElseThrow(() ->
                new ApiException(409, "RATE_MISSING", Map.of("carats", List.of(carat.code()), "date", today)));
    }
}
