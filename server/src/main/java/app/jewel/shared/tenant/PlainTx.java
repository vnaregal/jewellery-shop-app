package app.jewel.shared.tenant;

import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Runs work on platform tables in one transaction. No shop and no person is set, so shop tables show no rows. */
public final class PlainTx {

    private final ScopedTx tx;

    public PlainTx(DataSource appDataSource) {
        this.tx = new ScopedTx(appDataSource);
    }

    public <T> T run(Function<JdbcClient, T> work) {
        return tx.run(null, null, work);
    }
}
