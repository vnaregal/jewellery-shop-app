package app.jewel.setup;

import app.jewel.setup.internal.CaratStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The shop's carats, for other modules. Call these inside the shop's own transaction. */
@Component
public class Carats {

    private final CaratStore store;

    Carats(CaratStore store) {
        this.store = store;
    }

    /** In the order the owner chose, also the ones switched off. */
    public List<Carat> all(JdbcClient tx) {
        return store.all(tx);
    }

    public Optional<Carat> find(JdbcClient tx, UUID id) {
        return store.find(tx, id);
    }
}
