package app.jewel.billing;

import app.jewel.billing.internal.InvoiceStore;
import app.jewel.billing.internal.PaymentStore;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What the modules that sell something must know about its bill. */
@Component
public class Bills {

    public record Active(UUID id, String number, LocalDate date, BigDecimal total) {
    }

    /** A document of a job. {@code kind} is ORDER, BILL, RECEIPT or REFUND. A reversed payment counts as cancelled. */
    public record Found(UUID jobId, String kind, String number, boolean cancelled) {
    }

    private final InvoiceStore store;
    private final PaymentStore payments;

    Bills(InvoiceStore store, PaymentStore payments) {
        this.store = store;
        this.payments = payments;
    }

    public Optional<Active> active(JdbcClient tx, UUID jobId) {
        return store.active(tx, jobId).map(b -> new Active(b.id(), b.number(), b.invoiceDate(), b.total()));
    }

    /**
     * Bills, then receipts and refunds, each newest first. {@code letters} and {@code year} may be null, and {@code digits} has
     * no leading zeros.
     */
    public List<Found> byNumber(JdbcClient tx, String letters, String year, String digits, int most) {
        String last = "0".repeat(Math.max(0, 4 - digits.length())) + digits;
        List<Found> out = new ArrayList<>(store.byNumber(tx, letters, year, last, most));
        out.addAll(payments.byNumber(tx, letters, year, last, most));
        return out;
    }

    /** Every change of a job calls this first, with the job locked: what is on a bill stays as it is. */
    public void requireNone(JdbcClient tx, UUID jobId) {
        if (active(tx, jobId).isPresent()) {
            throw new ApiException(409, "BILL_ACTIVE");
        }
    }

    /** Those of these jobs that had a bill and have none now. */
    public Set<UUID> toBillAgain(JdbcClient tx, Collection<UUID> jobIds) {
        return store.withoutActive(tx, jobIds);
    }

    /** Jobs that had a bill and have none now. */
    public Set<UUID> toBillAgain(JdbcClient tx) {
        return store.withoutActive(tx);
    }
}
