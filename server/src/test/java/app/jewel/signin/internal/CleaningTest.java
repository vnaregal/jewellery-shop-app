package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CleaningTest extends HttpTest {

    @Autowired
    CleaningTasks tasks;

    private OffsetDateTime ago(Duration d) {
        return clock.instant().minus(d).atOffset(ZoneOffset.UTC);
    }

    private UUID otp(Duration age) {
        return db.sql("""
                insert into otp_request (mobile, install_id, created_at, expires_at) values ('x', 'x', :at, :at) returning id
                """).param("at", ago(age)).query(UUID.class).single();
    }

    private UUID session(UUID device, Duration lastSeen, Duration ended) {
        return db.sql("""
                insert into session (token_hash, device_id, created_at, token_issued_at, last_seen_at, ended_at)
                values (decode(replace(gen_random_uuid()::text, '-', ''), 'hex'), :d, :seen, :seen, :seen, :end) returning id
                """).param("d", device).param("seen", ago(lastSeen))
                .param("end", ended == null ? null : ago(ended), java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .query(UUID.class).single();
    }

    private boolean exists(String table, Object id) {
        return db.sql("select count(*) from " + table + " where id = :id").param("id", id).query(Integer.class).single() == 1;
    }

    @Test
    void oldOtpRowsGo() {
        UUID stays = otp(Duration.ofHours(23));
        UUID goes = otp(Duration.ofHours(25));
        tasks.cleanOtps();
        assertThat(exists("otp_request", stays)).isTrue();
        assertThat(exists("otp_request", goes)).isFalse();
    }

    @Test
    void oldSessionsGo() {
        UUID device = db.sql("""
                insert into device (app_user_id, phone_key_hash, pin_hash, platform)
                values (:u, decode(replace(gen_random_uuid()::text, '-', ''), 'hex'), 'x', 'IOS') returning id
                """).param("u", fx.user()).query(UUID.class).single();
        UUID open = session(device, Duration.ZERO, null);
        UUID ended6 = session(device, Duration.ofDays(6), Duration.ofDays(6));
        UUID ended8 = session(device, Duration.ofDays(8), Duration.ofDays(8));
        UUID timedOut6 = session(device, Duration.ofDays(6), null);
        UUID timedOut8 = session(device, Duration.ofDays(8), null);
        tasks.cleanSessions();
        assertThat(new boolean[] {exists("session", open), exists("session", ended6), exists("session", timedOut6)})
                .containsOnly(true);
        assertThat(new boolean[] {exists("session", ended8), exists("session", timedOut8)}).containsOnly(false);
    }

    @Test
    void oldLogRowsGo() {
        Long stays = logRow(Duration.ofDays(364));
        Long goes = logRow(Duration.ofDays(366));
        tasks.cleanLog();
        assertThat(exists("sign_in_log", stays)).isTrue();
        assertThat(exists("sign_in_log", goes)).isFalse();
    }

    private Long logRow(Duration age) {
        return db.sql("insert into sign_in_log (at, event) values (:at, 'X') returning id").param("at", ago(age))
                .query(Long.class).single();
    }

    @Test
    void aSecondRunAtTheSameMomentDoesNothing() {
        UUID old = otp(Duration.ofHours(25));
        new PlainTx(TestDb.get().app()).run(c -> {
            c.sql("select pg_advisory_xact_lock(:k)").param("k", CleaningTasks.LOCK).query().singleRow();
            Thread other = Thread.ofPlatform().start(tasks::cleanOtps);
            try {
                other.join(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            assertThat(other.isAlive()).as("does not wait").isFalse();
            return null;
        });
        assertThat(exists("otp_request", old)).isTrue();
        tasks.cleanOtps();
        assertThat(exists("otp_request", old)).isFalse();
    }
}
