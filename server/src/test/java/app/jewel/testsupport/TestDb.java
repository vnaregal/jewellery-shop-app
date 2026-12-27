package app.jewel.testsupport;

import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One PostgreSQL 18 container per JVM, with the two logins the server design uses:
 * jewel_owner (owns tables, runs Flyway) and jewel_app (what the server connects as).
 */
public final class TestDb {

    private static TestDb instance;

    private final PostgreSQLContainer container;
    private final DataSource owner;
    private final DataSource app;
    private boolean migrated;

    private TestDb() {
        container = new PostgreSQLContainer("postgres:18");
        container.start();
        DataSource admin = ds(container.getUsername(), container.getPassword());
        JdbcClient sql = JdbcClient.create(admin);
        sql.sql("CREATE ROLE jewel_owner LOGIN PASSWORD 'owner' NOSUPERUSER NOBYPASSRLS").update();
        sql.sql("CREATE ROLE jewel_app LOGIN PASSWORD 'app' NOSUPERUSER NOBYPASSRLS").update();
        sql.sql("ALTER SCHEMA public OWNER TO jewel_owner").update();
        owner = ds("jewel_owner", "owner");
        app = ds("jewel_app", "app");
    }

    public static synchronized TestDb get() {
        if (instance == null) {
            instance = new TestDb();
        }
        return instance;
    }

    private DataSource ds(String user, String password) {
        return new DriverManagerDataSource(container.getJdbcUrl(), user, password);
    }

    public String jdbcUrl() {
        return container.getJdbcUrl();
    }

    public DataSource owner() {
        return owner;
    }

    public DataSource app() {
        return app;
    }

    public synchronized void migrate() {
        if (migrated) {
            return;
        }
        Flyway.configure().dataSource(owner).locations("classpath:db/migration").load().migrate();
        migrated = true;
    }

    /** Empties every table in public (except Flyway's own), as the owner. */
    public void resetData() {
        JdbcClient sql = JdbcClient.create(owner);
        List<String> tables = sql.sql("""
                select tablename from pg_tables
                where schemaname = 'public' and tablename <> 'flyway_schema_history'
                """).query(String.class).list();
        if (!tables.isEmpty()) {
            sql.sql("TRUNCATE " + String.join(", ", tables) + " CASCADE").update();
        }
    }
}
