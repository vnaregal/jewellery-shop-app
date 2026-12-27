package app.jewel.shared.tenant;

import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** One transaction with at most one database setting, which ends with the transaction. */
final class ScopedTx {

    private final TransactionTemplate tx;
    private final JdbcClient client;

    ScopedTx(DataSource appDataSource) {
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(appDataSource));
        this.client = JdbcClient.create(appDataSource);
    }

    /** {@code setting} may be null: then no shop and no person is set. */
    <T> T run(String setting, UUID value, Function<JdbcClient, T> work) {
        // A nested run would join this transaction and overwrite its setting for the rest of the work.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("transactions cannot be nested");
        }
        return tx.execute(status -> {
            if (setting != null) {
                client.sql("select set_config(:name, :value, true)").param("name", setting)
                        .param("value", value.toString()).query().singleRow();
            }
            return work.apply(client);
        });
    }
}
