package app.jewel.directory.internal;

import app.jewel.customers.CustomerAnswer;
import app.jewel.customers.Customers;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Jobs.Balance;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Page;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What the shop knows about one customer (FR-CUS-02). */
@Component
public class CustomerPages {

    /** The customer with what is owed. */
    public record CustomerPage(@JsonUnwrapped CustomerAnswer customer, Jobs.Money money) {
    }

    /** {@code due} is null for an estimate, which nobody owes yet. */
    public record Row(UUID id, String type, String number, String status, LocalDate businessDate, BigDecimal total, BigDecimal due,
            boolean estimated) {
    }

    private final Customers customers;
    private final Jobs jobs;

    CustomerPages(Customers customers, Jobs jobs) {
        this.customers = customers;
        this.jobs = jobs;
    }

    public CustomerPage read(JdbcClient tx, UUID id) {
        return new CustomerPage(customers.answer(tx, id), jobs.money(tx, id));
    }

    /** Newest first. */
    public Page<Row> jobs(JdbcClient tx, UUID id, String cursor, int size) {
        Jobs.After after = Cursor.read(cursor, 2, p -> new Jobs.After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        customers.answer(tx, id); // 404 when there is no such customer
        Page<Job> page = Page.of(jobs.newestOf(tx, id, after, size + 1), size, j -> Cursor.write(j.createdAt().toString(), j.id().toString()));
        Map<UUID, Balance> balances = jobs.balances(tx, page.items().stream().map(Job::id).toList());
        List<Row> rows = page.items().stream().map(j -> row(j, balances.get(j.id()))).toList();
        return new Page<>(rows, page.nextCursor());
    }

    private static Row row(Job j, Balance b) {
        return new Row(j.id(), j.type(), j.number(), j.status(), j.businessDate(), b.billTotal(),
                j.status().equals("DRAFT") ? null : b.due(), b.estimated());
    }
}
