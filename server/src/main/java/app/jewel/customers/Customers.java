package app.jewel.customers;

import app.jewel.customers.internal.CustomerStore;
import app.jewel.shared.error.ApiException;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The shop's customers, for the modules that do work for them. Call these inside the shop's own transaction. */
@Component
public class Customers {

    private final CustomerStore store;

    Customers(CustomerStore store) {
        this.store = store;
    }

    /** New work needs a customer who is there, and not merged into another one or hidden. */
    public void requireOpen(JdbcClient tx, UUID id) {
        if (!store.isOpen(tx, id)) {
            throw ApiException.invalidField("customerId");
        }
    }

    /** Never log these. */
    public Map<UUID, String> names(JdbcClient tx, Collection<UUID> ids) {
        return store.names(tx, ids);
    }
}
