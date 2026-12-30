package app.jewel.customers;

import app.jewel.customers.internal.CustomerStore;
import app.jewel.customers.internal.CustomerStore.After;
import app.jewel.customers.internal.CustomerStore.Placed;
import app.jewel.shared.error.ApiException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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

    /** What a list shows. */
    public record Entry(UUID id, String name, String mobile, String address) {
        @Override
        public String toString() {
            return "Entry[" + id + "]";
        }
    }

    /** A customer nobody else can change or give new work now. {@code open} means neither merged nor hidden. */
    public record Locked(UUID id, int version, boolean open) {
    }

    /** Instead of the name of a customer whose details were erased. */
    public static final String HIDDEN_NAME = "Hidden customer";

    private static final Pattern PART_OF_A_NUMBER = Pattern.compile("[0-9 +-]*[0-9][0-9 +-]*");

    private final CustomerStore store;

    Customers(CustomerStore store) {
        this.store = store;
    }

    /**
     * New work needs a customer who is there, and not merged into another one or hidden. It stays so until the end of this
     * transaction.
     */
    public void requireOpen(JdbcClient tx, UUID id) {
        if (!store.stayOpen(tx, id)) {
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

    /** Before merging or hiding. Lock all their jobs first. The answer also has the records merged into these. */
    public Map<UUID, Locked> lockForClosing(JdbcClient tx, Collection<UUID> ids) {
        Map<UUID, Locked> out = store.lockForClosing(tx, ids).stream().collect(Collectors.toMap(Locked::id, c -> c));
        if (!out.keySet().containsAll(ids)) {
            throw ApiException.notFound();
        }
        return out;
    }

    /**
     * Fills what is missing in {@code keptId} from {@code duplicateId} and closes the duplicate. Lock both with
     * {@link #lockForClosing} first.
     */
    public void absorb(JdbcClient tx, UUID keptId, UUID duplicateId) {
        CustomerStore.Customer kept = store.find(tx, keptId).orElseThrow(ApiException::notFound);
        CustomerStore.Customer duplicate = store.find(tx, duplicateId).orElseThrow(ApiException::notFound);
        if (!store.change(tx, kept.filledFrom(duplicate))) {
            throw ApiException.versionChanged();
        }
        store.closeInto(tx, duplicateId, keptId);
    }

    /** Erases the details, also in the records merged into this one, and returns how many those were. */
    public int erase(JdbcClient tx, UUID id, Instant at) {
        return store.erase(tx, id, HIDDEN_NAME, at) - 1;
    }

    /** The details were erased, so no new bill can be made. */
    public boolean hidden(JdbcClient tx, UUID id) {
        return store.find(tx, id).orElseThrow(ApiException::notFound).hidden();
    }

    /** One customer, without warnings. */
    public CustomerAnswer answer(JdbcClient tx, UUID id) {
        return new CustomerAnswer(store.find(tx, id).orElseThrow(ApiException::notFound), List.of());
    }

    /** Customers in use with this in their name or mobile number, newest first. */
    public List<Entry> search(JdbcClient tx, String typed, int most) {
        return page(tx, typed, null, most).stream().map(Placed::entry).toList();
    }

    /** {@code typed} is null for every customer, {@code after} for the first page. */
    List<Placed> page(JdbcClient tx, String typed, After after, int count) {
        boolean number = typed != null && PART_OF_A_NUMBER.matcher(typed).matches();
        return store.search(tx, number ? null : typed, number ? withoutPrefix(typed) : null, after, count);
    }

    /** The digits to look for inside a ten-digit number: 098765, +91 98765 and 98765 all mean the same. */
    private static String withoutPrefix(String typed) {
        String digits = typed.replaceAll("[^0-9]", "");
        if (typed.startsWith("+91") || digits.length() == 12 && digits.startsWith("91")) {
            return digits.substring(2);
        }
        return digits.length() > 1 && digits.startsWith("0") ? digits.substring(1) : digits;
    }

    /** Never log these. */
    public Map<UUID, String> names(JdbcClient tx, Collection<UUID> ids) {
        return store.names(tx, ids);
    }
}
