package app.jewel.orders.internal;

import app.jewel.jobs.Price;
import app.jewel.setup.Carat;
import app.jewel.setup.Carats;
import app.jewel.setup.OrnamentTypes;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The shop's ornament types and carats, also the ones switched off. */
@Component
public class ShopLists {

    public static final int MOST_ITEMS = 30;

    private final OrnamentTypes types;
    private final Carats carats;

    ShopLists(OrnamentTypes types, Carats carats) {
        this.types = types;
        this.carats = carats;
    }

    public Map<UUID, OrnamentType> types(JdbcClient tx) {
        return types.all(tx).stream().collect(Collectors.toMap(OrnamentType::id, Function.identity()));
    }

    public Map<UUID, Carat> carats(JdbcClient tx) {
        return carats.all(tx).stream().collect(Collectors.toMap(Carat::id, Function.identity()));
    }

    public ItemReader reader(JdbcClient tx) {
        return new ItemReader(types(tx), carats(tx));
    }

    /** What is taken off these items together. */
    public static BigDecimal discount(Collection<Price> prices) {
        return prices.stream().map(p -> p.result().discount()).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }
}
