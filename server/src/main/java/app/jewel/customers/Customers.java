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

    /** The customer as a bill shows them. Everything but the name may be null. */
    public record BillCustomer(UUID id, String name, String address, String deliveryAddress, String stateCode,
            String mobile, String gstin, String pan) {
        @Override
        public String toString() {
            return "BillCustomer[" + id + "]";
        }
    }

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

    public BillCustomer forBill(JdbcClient tx, UUID id) {
        CustomerStore.Customer c = store.find(tx, id).orElseThrow(ApiException::notFound);
        return new BillCustomer(c.id(), c.name(), c.address(), c.deliveryAddress(), c.stateCode(), c.mobile(), c.gstin(), c.pan());
    }

    /** One at a time adds up this customer's cash. Lock the job first. New work for the customer does not wait. */
    public void lock(JdbcClient tx, UUID id) {
        store.lock(tx, id);
    }

    /** Never log these. */
    public Map<UUID, String> names(JdbcClient tx, Collection<UUID> ids) {
        return store.names(tx, ids);
    }
}
