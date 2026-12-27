package app.jewel.shared.tenant;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Runs work in one transaction with the person set, before a shop is chosen. The database then shows that
 * person's own memberships in every shop, and no other shop data.
 */
public final class UserTx {

    private final ScopedTx tx;

    public UserTx(DataSource appDataSource) {
        this.tx = new ScopedTx(appDataSource);
    }

    public <T> T run(UUID userId, Function<JdbcClient, T> work) {
        return tx.run("app.user_id", Objects.requireNonNull(userId, "userId"), work);
    }
}
