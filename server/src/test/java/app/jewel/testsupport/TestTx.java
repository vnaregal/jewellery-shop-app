package app.jewel.testsupport;

import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs work as jewel_app in one transaction that is always rolled back, with the shop (and user) set. */
public final class TestTx {

    private TestTx() {
    }

    public static <T> T asApp(UUID tenant, Function<JdbcClient, T> work) {
        return asApp(tenant, null, work);
    }

    public static <T> T asApp(UUID tenant, UUID user, Function<JdbcClient, T> work) {
        DataSource ds = TestDb.get().app();
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        return tx.execute(status -> {
            status.setRollbackOnly();
            JdbcClient c = JdbcClient.create(ds);
            if (tenant != null) {
                c.sql("select set_config('app.tenant_id', :v, true)").param("v", tenant.toString()).query().singleRow();
            }
            if (user != null) {
                c.sql("select set_config('app.user_id', :v, true)").param("v", user.toString()).query().singleRow();
            }
            return work.apply(c);
        });
    }
}
