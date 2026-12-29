package app.jewel.setup;

import app.jewel.setup.internal.Category;
import app.jewel.setup.internal.CategoryStore;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The shop's ornament types and their usual charges, for other modules. Call these inside the shop's transaction. */
@Component
public class OrnamentTypes {

    /** {@code wastageType} is PERCENT or GRAMS. {@code hsn} may be null. */
    public record OrnamentType(UUID id, String nameEn, String nameKn, String hsn, boolean active, String wastageType,
            BigDecimal wastageValue, BigDecimal makingRate, BigDecimal minMaking) {
    }

    private final CategoryStore store;

    OrnamentTypes(CategoryStore store) {
        this.store = store;
    }

    public Optional<OrnamentType> find(JdbcClient tx, UUID id) {
        return store.find(tx, id).map(OrnamentTypes::of);
    }

    /** Also the ones switched off. */
    public List<OrnamentType> all(JdbcClient tx) {
        return store.all(tx).stream().map(OrnamentTypes::of).toList();
    }

    private static OrnamentType of(Category c) {
        return new OrnamentType(c.id(), c.nameEn(), c.nameKn(), c.hsn(), c.active(), c.wastageType().name(), c.wastageValue(),
                c.makingRate(), c.minMaking());
    }
}
