package app.jewel.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the database refuses about customers, whatever the server does. */
class CustomerRulesTest {

    private static Fixtures fx;
    private static JdbcClient owner;
    private final UUID customer = fx.customer(fx.tenant());

    @BeforeAll
    static void setUp() {
        TestDb.get().migrate();
        fx = new Fixtures();
        owner = JdbcClient.create(TestDb.get().owner());
    }

    private int set(String values) {
        return owner.sql("update customer set " + values + " where id = :id").param("id", customer).update();
    }

    @Test
    void notMergedIntoItself() {
        assertThatThrownBy(() -> set("merged_into_id = id")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"mobile = '+919812345678'", "address = 'Market Road'", "delivery_address = 'Keshwapur'",
            "state_code = '29'", "email = 'k@example.com'", "pan = 'QWXYZ1234K'", "gstin = '29ABCDE1234F1ZW'",
            "message_consent_at = now()"})
    void hiddenIsEmpty(String detail) {
        String empty = "mobile = null, address = null, delivery_address = null, state_code = null, email = null, pan = null, "
                + "gstin = null, message_consent_at = null";
        set(empty);
        assertThat(set("hidden_at = now()")).isOne();
        assertThatThrownBy(() -> set(detail)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
