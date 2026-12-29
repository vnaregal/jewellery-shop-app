package app.jewel.rates;

import app.jewel.rates.internal.RateStore;
import app.jewel.setup.Carat;
import app.jewel.setup.Carats;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.time.ShopDay;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

    /** More than 10% away from the last rate, such as 1,030 typed for 10,300 (L5). */
    public static boolean unusual(BigDecimal last, BigDecimal rate) {
        return rate.subtract(last).abs().multiply(BigDecimal.TEN).compareTo(last) > 0;
    }

    /** Refuses with RATE_MISSING when nobody has entered a rate today. An earlier day's rate is never used. */
    public TodayRate today(JdbcClient tx, UUID tenantId, UUID caratId) {
        return todayFor(tx, tenantId, List.of(caratId)).get(caratId);
    }

    /** The same for several carats. One refusal names every carat that needs a rate. */
    public Map<UUID, TodayRate> todayFor(JdbcClient tx, UUID tenantId, Collection<UUID> caratIds) {
        LocalDate today = days.today(tx, tenantId);
        Map<UUID, TodayRate> out = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(caratIds)) {
            Carat carat = carats.find(tx, id).orElseThrow(ApiException::notFound);
            store.onDay(tx, id, today).ifPresentOrElse(e -> out.put(id, new TodayRate(e.id(), e.rate())),
                    () -> missing.add(carat.code()));
        }
        if (!missing.isEmpty()) {
            throw new ApiException(409, "RATE_MISSING", Map.of("carats", missing, "date", today));
        }
        return out;
    }
}
