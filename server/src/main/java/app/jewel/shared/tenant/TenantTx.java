package app.jewel.shared.tenant;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in one transaction with the active shop set for the database's row level security.
 * The setting lasts only until the transaction ends (LLD 2.1 step 5), so a pooled connection never carries
 * one shop's id into the next request. Commits on return, rolls back on any exception.
 * Nesting is refused: calling {@code run} while a transaction is already open throws.
 */
public final class TenantTx {

    private final TransactionTemplate tx;
    private final JdbcClient client;

    public TenantTx(DataSource appDataSource) {
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(appDataSource));
        this.client = JdbcClient.create(appDataSource);
    }

    public <T> T run(UUID tenantId, Function<JdbcClient, T> work) {
        Objects.requireNonNull(tenantId, "tenantId");
        // A nested run would join this transaction and overwrite its shop setting for the rest of the work.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("TenantTx.run cannot be nested inside another transaction");
        }
        return tx.execute(status -> {
            client.sql("select set_config('app.tenant_id', :id, true)").param("id", tenantId.toString())
                    .query().singleRow();
            return work.apply(client);
        });
    }

    public void runVoid(UUID tenantId, Consumer<JdbcClient> work) {
        run(tenantId, c -> {
            work.accept(c);
            return null;
        });
    }
}
