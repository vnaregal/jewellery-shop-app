package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestTx;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

class GrantsTest {

    static JdbcClient owner;

    @BeforeAll
    static void migrate() {
        TestDb.get().migrate();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    record Expected(String table, String privileges, String updateColumns) {
    }

    private static List<Expected> expected() throws IOException {
        try (var in = GrantsTest.class.getResourceAsStream("/expected-grants.csv")) {
            List<Expected> out = new ArrayList<>();
            String[] lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R");
            for (int i = 1; i < lines.length; i++) {
                if (lines[i].isBlank()) {
                    continue;
                }
                String[] f = lines[i].split(",", -1);
                out.add(new Expected(f[0], f[1], f[2]));
            }
            return out;
        }
    }

    @Test
    void grantsMatchLld() throws IOException {
        List<String> problems = new ArrayList<>();
        List<Expected> exp = expected();
        List<String> relations = owner.sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'public' and c.relkind in ('r', 'v')
                """).query(String.class).list();
        assertThat(relations).as("every table has an expected row")
                .containsExactlyInAnyOrderElementsOf(
                        java.util.stream.Stream.concat(exp.stream().map(Expected::table), java.util.stream.Stream.of("flyway_schema_history")).toList());
        for (Expected e : exp) {
            TreeSet<String> actual = new TreeSet<>();
            for (String p : List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER")) {
                boolean has = owner.sql("select has_table_privilege('jewel_app', :t, :p)")
                        .param("t", "public." + e.table()).param("p", p).query(Boolean.class).single();
                if (has) {
                    actual.add(p);
                }
            }
            String actualPrivs = String.join(";", actual);
            if (!actualPrivs.equals(e.privileges())) {
                problems.add(e.table() + ": expected " + e.privileges() + " but was " + actualPrivs);
            }
            if (!e.privileges().contains("UPDATE")) { // no table-wide UPDATE: no column may be updatable either
                TreeSet<String> cols = new TreeSet<>(owner.sql("""
                        select attname from pg_attribute
                        where attrelid = ('public.' || :t)::regclass and attnum > 0 and not attisdropped
                          and has_column_privilege('jewel_app', ('public.' || :t)::regclass, attnum, 'UPDATE')
                        """).param("t", e.table()).query(String.class).list());
                TreeSet<String> want = e.updateColumns().isEmpty() ? new TreeSet<>() : new TreeSet<>(List.of(e.updateColumns().split(";")));
                if (!cols.equals(want)) {
                    problems.add(e.table() + ": update columns expected " + want + " but was " + cols);
                }
            }
        }
        assertThat(owner.sql("select has_table_privilege('jewel_app', 'public.flyway_schema_history', 'SELECT')")
                .query(Boolean.class).single()).as("flyway history is private").isFalse();
        assertThat(problems).isEmpty();
    }

    @Test
    void appRoleOwnsNothing() {
        assertThat(owner.sql("""
                select tablename from pg_tables where schemaname = 'public' and tableowner <> 'jewel_owner'
                """).query(String.class).list()).isEmpty();
        assertThat(owner.sql("select rolbypassrls || ',' || rolsuper from pg_roles where rolname = 'jewel_app'")
                .query(String.class).single()).isEqualTo("false,false");
    }

    @Test
    void paymentCannotBeChanged() {
        Fixtures fx = new Fixtures();
        UUID t = fx.tenant();
        UUID job = fx.job(t, fx.customer(t), "SALE");
        fx.payment(t, job, "RECEIPT", new BigDecimal("10.00"));
        assertThatThrownBy(() -> TestTx.asApp(t, c -> c.sql("update payment set amount = 1").update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> TestTx.asApp(t, c -> c.sql("delete from payment").update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
    }
}
