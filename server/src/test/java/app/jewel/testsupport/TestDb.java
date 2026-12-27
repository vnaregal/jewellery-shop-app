package app.jewel.testsupport;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One PostgreSQL 18 database per JVM, with the two logins the server design uses:
 * jewel_owner (owns tables, runs Flyway) and jewel_app (what the server connects as).
 * test-fast.sh gives one running server in TEST_DB_SERVER (host:port) for all its JVMs; otherwise a container starts here.
 */
public final class TestDb {

    private static TestDb instance;

    private final String url;
    private final DataSource owner;
    private final DataSource app;
    private boolean migrated;

    private TestDb() {
        // As the server does: PostgreSQL 18 refuses the old Windows zone name Asia/Calcutta.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        String server = System.getenv("TEST_DB_SERVER");
        if (server == null) {
            PostgreSQLContainer container = new PostgreSQLContainer("postgres:18").withUsername("postgres").withPassword("test");
            container.start();
            server = container.getHost() + ":" + container.getMappedPort(5432);
        }
        String database = "jewel_" + UUID.randomUUID().toString().replace("-", "");
        DataSource admin = new DriverManagerDataSource(url(server, "postgres"), "postgres", "test");
        waitFor(admin);
        JdbcClient.create(admin).sql("CREATE DATABASE " + database).update();
        url = url(server, database);
        JdbcClient sql = JdbcClient.create(new DriverManagerDataSource(url, "postgres", "test"));
        // Roles belong to the whole server, so another JVM may have made them.
        for (String role : List.of("owner", "app")) {
            sql.sql("DO $$ BEGIN CREATE ROLE jewel_" + role + " LOGIN PASSWORD '" + role + "' NOSUPERUSER NOBYPASSRLS; "
                    + "EXCEPTION WHEN duplicate_object OR unique_violation THEN NULL; END $$").update();
        }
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

    /** test-fast.sh starts the server while the code compiles, so it may still be starting. */
    private static void waitFor(DataSource admin) {
        for (int attempt = 1; ; attempt++) {
            try (Connection c = admin.getConnection()) {
                return;
            } catch (SQLException e) {
                if (attempt == 60) {
                    throw new IllegalStateException("PostgreSQL did not start", e);
                }
                LockSupport.parkNanos(1_000_000_000L);
            }
        }
    }

    private static String url(String server, String database) {
        return "jdbc:postgresql://" + server + "/" + database;
    }

    private DataSource ds(String user, String password) {
        HikariDataSource pool = new HikariDataSource();
        pool.setJdbcUrl(url);
        pool.setUsername(user);
        pool.setPassword(password);
        pool.setMaximumPoolSize(20);
        pool.setMinimumIdle(0);
        return pool;
    }

    public String jdbcUrl() {
        return url;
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
