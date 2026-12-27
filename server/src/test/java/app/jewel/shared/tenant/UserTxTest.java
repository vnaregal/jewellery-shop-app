package app.jewel.shared.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.TransactionException;

class UserTxTest {

    static SingleConnectionDataSource oneConnection;
    static TenantTx tenantTx;
    static UserTx userTx;
    static PlainTx plainTx;
    static UUID shopA;
    static UUID person;

    @BeforeAll
    static void setUp() {
        TestDb db = TestDb.get();
        db.migrate();
        Fixtures fx = new Fixtures();
        oneConnection = new SingleConnectionDataSource(db.jdbcUrl(), "jewel_app", "app", true);
        tenantTx = new TenantTx(oneConnection);
        userTx = new UserTx(oneConnection);
        plainTx = new PlainTx(oneConnection);
        shopA = fx.tenant();
        UUID shopB = fx.tenant();
        person = fx.user();
        fx.memberFor(shopA, person, "STAFF");
        fx.memberFor(shopB, person, "GOLDSMITH");
    }

    @AfterAll
    static void close() {
        oneConnection.destroy();
    }

    private static int memberships(JdbcClient c) {
        return c.sql("select count(*) from membership").query(Integer.class).single();
    }

    @Test
    void ownMembershipsInEveryShopVisible() {
        List<UUID> people = userTx.run(person, c -> c.sql("select app_user_id from membership").query(UUID.class).list());
        assertThat(people).containsExactly(person, person);
    }

    @Test
    void userDoesNotLeak() {
        userTx.run(person, UserTxTest::memberships);
        assertThat(memberships(JdbcClient.create(oneConnection))).isZero();
        int plain = plainTx.run(UserTxTest::memberships);
        assertThat(plain).isZero();
    }

    @Test
    void nestedRunIsRefused() {
        List<Consumer<Runnable>> kinds = List.of(
                r -> tenantTx.runVoid(shopA, c -> r.run()),
                r -> userTx.run(person, c -> { r.run(); return null; }),
                r -> plainTx.run(c -> { r.run(); return null; }));
        for (Consumer<Runnable> outer : kinds) {
            for (Consumer<Runnable> inner : kinds) {
                assertThatThrownBy(() -> outer.accept(() -> inner.accept(() -> { })))
                        .isInstanceOf(TransactionException.class);
            }
        }
    }
}
