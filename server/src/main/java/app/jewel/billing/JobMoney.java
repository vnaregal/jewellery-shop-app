package app.jewel.billing;

import app.jewel.billing.internal.Payments;
import app.jewel.jobs.Job;
import app.jewel.shared.input.Fields;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Money of a job, for the modules that cancel one. The job must be locked. */
@Component
public class JobMoney {

    private final Payments payments;

    JobMoney(Payments payments) {
        this.payments = payments;
    }

    /** Received and not given back, with old gold at its value. */
    public BigDecimal net(JdbcClient tx, UUID jobId) {
        return payments.net(tx, jobId);
    }

    /**
     * Gives {@code refundAmount} back by {@code refundMethod} and returns {@code keepAmount}, which the shop keeps. The two
     * must make up everything that was received.
     */
    public BigDecimal settleCancelled(JdbcClient tx, Principal person, Job job, Fields f, String reason) {
        return payments.settleCancelled(tx, person, job, f, reason);
    }
}
