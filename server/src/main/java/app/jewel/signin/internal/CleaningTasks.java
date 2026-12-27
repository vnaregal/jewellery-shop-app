package app.jewel.signin.internal;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.time.Duration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes sign-in rows that are no longer needed (LLD 11.1). With two server copies, one does the work. */
@Component
class CleaningTasks {

    static final long LOCK = 0x4A4557434CL;
    private static final Duration OTP_KEPT = Duration.ofHours(24);
    private static final Duration SESSION_KEPT = Duration.ofDays(7);
    private static final Duration LOG_KEPT = Duration.ofDays(365);
    /** Small steps, so that no single statement comes near the 5-second limit. */
    private static final int STEP = 5000;

    private final PlainTx plainTx;
    private final Clock clock;
    private final SignInLimits limits;

    CleaningTasks(PlainTx plainTx, Clock clock, SignInLimits limits) {
        this.plainTx = plainTx;
        this.clock = clock;
        this.limits = limits;
    }

    @Scheduled(cron = "0 7 * * * *")
    void cleanOtps() {
        clean("""
                delete from otp_request where id in (select id from otp_request where created_at < :before limit :step)
                """, OTP_KEPT);
    }

    @Scheduled(cron = "0 17 * * * *")
    void cleanSessions() {
        // A session that timed out has no ended_at. It ended when it had been idle too long.
        clean("""
                delete from session where id in (
                    select id from session
                    where ended_at < :before or (ended_at is null and last_seen_at < :seen) limit :step)
                """, SESSION_KEPT);
    }

    @Scheduled(cron = "0 27 21 * * *")
    void cleanLog() {
        clean("""
                delete from sign_in_log where id in (select id from sign_in_log where at < :before limit :step)
                """, LOG_KEPT);
    }

    private void clean(String sql, Duration kept) {
        int deleted;
        do {
            deleted = plainTx.run(c -> {
                boolean mine = c.sql("select pg_try_advisory_xact_lock(:k)").param("k", LOCK).query(Boolean.class).single();
                return !mine ? 0 : c.sql(sql).param("before", DbTime.of(clock.instant().minus(kept)))
                        .param("seen", DbTime.of(clock.instant().minus(kept).minus(limits.sessionIdle())))
                        .param("step", STEP).update();
            });
        } while (deleted == STEP);
    }
}
