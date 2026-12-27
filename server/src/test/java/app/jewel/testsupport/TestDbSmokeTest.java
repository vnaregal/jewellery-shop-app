package app.jewel.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class TestDbSmokeTest {

    @Test
    void connectsAsBothRoles() {
        TestDb db = TestDb.get();
        db.migrate();

        assertThat(JdbcClient.create(db.owner()).sql("select current_user").query(String.class).single())
                .isEqualTo("jewel_owner");
        assertThat(JdbcClient.create(db.app()).sql("select current_user").query(String.class).single())
                .isEqualTo("jewel_app");

        var flags = JdbcClient.create(db.owner())
                .sql("select rolbypassrls || ',' || rolsuper from pg_roles where rolname = 'jewel_app'")
                .query(String.class).single();
        assertThat(flags).isEqualTo("false,false");
    }
}
