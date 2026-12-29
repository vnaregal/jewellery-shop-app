package app.jewel.billing.internal;

import app.jewel.customers.Customers;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Jobs.Balance;
import app.jewel.setup.ShopSettings;
import app.jewel.setup.ShopSettings.MoneyLimits;
import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What must be asked or refused before money is taken (LLD 7.5, FR-PAY-06). The job must be locked. */
@Component
class MoneyRules {

    private static final Set<String> OPEN = Set.of("BOOKED", "IN_PROGRESS", "READY", "DELIVERED");

    private final Jobs jobs;
    private final Customers customers;
    private final ShopSettings settings;
    private final PaymentStore payments;

    MoneyRules(Jobs jobs, Customers customers, ShopSettings settings, PaymentStore payments) {
        this.jobs = jobs;
        this.customers = customers;
        this.settings = settings;
        this.payments = payments;
    }

    /** Not for a draft, and not for a job that was cancelled. */
    static void canReceive(Job job) {
        if (!OPEN.contains(job.status())) {
            throw stepNotAllowed();
        }
    }

    static ApiException stepNotAllowed() {
        return new ApiException(409, "STEP_NOT_ALLOWED");
    }

    /** An advance above the estimate may be meant. More than a bill never is. */
    void notMoreThanDue(JdbcClient tx, Job job, BigDecimal amount, Acknowledged answers) {
        Balance balance = jobs.balance(tx, job.id());
        if (amount.compareTo(balance.due()) > 0) {
            answers.ask("MORE_THAN_DUE", balance.estimated(), Map.of("due", balance.due()));
        }
    }

    /**
     * Adds the new cash to this customer's cash of the day and, separately, to this job's cash. The customer is locked
     * first, so that two payments for two jobs cannot both slip under a limit.
     */
    void cashWithinLimits(JdbcClient tx, Job job, LocalDate day, BigDecimal amount, boolean panKnown, Acknowledged answers) {
        customers.lock(tx, job.customerId());
        BigDecimal ofTheDay = payments.cash(tx, jobs.ofCustomer(tx, job.customerId()), day);
        BigDecimal ofTheJob = payments.cash(tx, List.of(job.id()), null);
        BigDecimal total = ofTheDay.max(ofTheJob).add(amount);
        MoneyLimits limits = settings.limits(tx);
        if (total.compareTo(limits.cash()) >= 0) {
            answers.ask("CASH_LIMIT", limits.cashWarnOnly(), Map.of("limit", limits.cash(), "total", total));
        }
        panWhenNeeded(limits, total, panKnown, answers);
    }

    /** From the limit on, the shop needs the customer's PAN, or Form 97 on paper. */
    static void panWhenNeeded(MoneyLimits limits, BigDecimal total, boolean panKnown, Acknowledged answers) {
        if (total.compareTo(limits.pan()) >= 0 && !panKnown) {
            answers.ask("PAN_NEEDED", true, Map.of("limit", limits.pan()));
        }
    }
}
