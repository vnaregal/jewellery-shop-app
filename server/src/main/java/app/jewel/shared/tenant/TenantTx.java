package app.jewel.shared.tenant;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Runs work in one transaction with the active shop set for the database's row level security.
 * The setting lasts only until the transaction ends (LLD 2.1 step 5), so a pooled connection never carries
 * one shop's id into the next request. Commits on return, rolls back on any exception.
 * Nesting is refused: calling {@code run} while a transaction is already open throws.
 */
public final class TenantTx {

    private final ScopedTx tx;

    public TenantTx(DataSource appDataSource) {
        this.tx = new ScopedTx(appDataSource);
    }

    public <T> T run(UUID tenantId, Function<JdbcClient, T> work) {
        return tx.run("app.tenant_id", Objects.requireNonNull(tenantId, "tenantId"), work);
    }

    public void runVoid(UUID tenantId, Consumer<JdbcClient> work) {
        run(tenantId, c -> {
            work.accept(c);
            return null;
        });
    }
}
