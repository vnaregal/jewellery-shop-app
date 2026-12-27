package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.Schema;
import app.jewel.testsupport.TestDb;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class SchemaStructureTest {

    static JdbcClient owner;

    @BeforeAll
    static void migrate() {
        TestDb db = TestDb.get();
        db.migrate();
        owner = JdbcClient.create(db.owner());
    }

    private static String columnType(String table, String column) {
        return owner.sql("""
                select data_type || coalesce('(' || numeric_precision || ',' || numeric_scale || ')', '')
                from information_schema.columns
                where table_schema = 'public' and table_name = :t and column_name = :c
                """).param("t", table).param("c", column).query(String.class).single();
    }

    @Test
    void thirtyEightTables() {
        List<String> tables = owner.sql("""
                select table_name from information_schema.tables
                where table_schema = 'public' and table_type = 'BASE TABLE' and table_name <> 'flyway_schema_history'
                """).query(String.class).list();
        List<String> expected = new ArrayList<>(Schema.PLATFORM_TABLES);
        expected.addAll(Schema.SHOP_TABLES);
        assertThat(tables).hasSize(38).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(owner.sql("select count(*) from information_schema.views where table_schema = 'public' and table_name = 'job_balance'")
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void auditRecordsMustNameTheirEntityAndRequest() {
        var columns = owner.sql("""
                select column_name from information_schema.columns
                where table_schema = 'public' and table_name = 'audit_log' and is_nullable = 'NO'
                """).query(String.class).list();
        assertThat(columns).contains("entity_id", "request_id", "by_member", "action", "entity");
    }

    @Test
    void noFloatingPoint() {
        assertThat(owner.sql("""
                select table_name || '.' || column_name from information_schema.columns
                where table_schema = 'public' and data_type in ('real', 'double precision')
                """).query(String.class).list()).isEmpty();
    }

    @Test
    void moneyWeightRateTypes() {
        assertThat(columnType("payment", "amount")).isEqualTo("numeric(14,2)");
        assertThat(columnType("price_calculation", "net_weight")).isEqualTo("numeric(12,3)");
        assertThat(columnType("daily_rate", "rate")).isEqualTo("numeric(14,2)");
        assertThat(columnType("shop_settings", "cash_limit")).isEqualTo("numeric(14,2)");
    }

    @Test
    void shopTablesHaveTenantFirstInPrimaryKey() {
        for (String table : Schema.SHOP_TABLES) {
            String firstKeyColumn = owner.sql("""
                    select a.attname from pg_index i
                    join pg_attribute a on a.attrelid = i.indrelid and a.attnum = i.indkey[0]
                    where i.indrelid = ('public.' || :t)::regclass and i.indisprimary
                    """).param("t", table).query(String.class).single();
            assertThat(firstKeyColumn).as(table).isEqualTo("tenant_id");
        }
    }

    @Test
    void everyLinkBetweenShopTablesIncludesTenant() {
        List<String> bad = owner.sql("""
                select c.conrelid::regclass || ' -> ' || c.confrelid::regclass || ' (' || c.conname || ')'
                from pg_constraint c
                where c.contype = 'f'
                  and c.conrelid::regclass::text = any(:shop) and c.confrelid::regclass::text = any(:shop)
                  and not exists (
                      select 1 from pg_attribute a
                      where a.attrelid = c.conrelid and a.attname = 'tenant_id' and a.attnum = any(c.conkey))
                """).param("shop", Schema.SHOP_TABLES.toArray(String[]::new)).query(String.class).list();
        assertThat(bad).isEmpty();
    }
}
