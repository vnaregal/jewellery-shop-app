package app.jewel.billing.internal;

import app.jewel.audit.Audit;
import app.jewel.billing.DocType;
import app.jewel.billing.Numbering;
import app.jewel.billing.internal.PaymentStore.Entry;
import app.jewel.customers.Customers;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.setup.Members;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.Patterns;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Money in and out of a job (LLD 7.5). Every change locks the job first. */
@Component
public class Payments {

    private enum Money { CASH, UPI, CARD, BANK }

    private final Jobs jobs;
    private final Customers customers;
    private final Members members;
    private final PaymentStore store;
    private final MoneyRules rules;
    private final ShopDay days;
    private final Audit audit;
    private final Clock clock;
    private final Numbering numbering = new Numbering();

    Payments(Jobs jobs, Customers customers, Members members, PaymentStore store, MoneyRules rules, ShopDay days, Audit audit,
            Clock clock) {
        this.jobs = jobs;
        this.customers = customers;
        this.members = members;
        this.store = store;
        this.rules = rules;
        this.days = days;
        this.audit = audit;
        this.clock = clock;
    }

    public Payment receive(JdbcClient tx, Principal person, Fields f) {
        UUID jobId = f.id("jobId", null);
        Money method = f.choice("method", null, Money.class);
        BigDecimal amount = amount(f, "amount");
        String reference = f.text("reference", null, 100, Need.OPTIONAL);
        String pan = f.code("payerPan", null, Patterns.PAN, Need.OPTIONAL);
        Acknowledged answers = Acknowledged.read(f, "MORE_THAN_DUE", "CASH_LIMIT", "PAN_NEEDED");
        f.check();
        Job job = jobs.lock(tx, jobId);
        MoneyRules.canReceive(job);
        rules.notMoreThanDue(tx, job, amount, answers);
        LocalDate today = days.today(tx, person.tenantId());
        if (method == Money.CASH) {
            boolean panKnown = pan != null || customers.forBill(tx, job.customerId()).pan() != null;
            rules.cashWithinLimits(tx, job, today, amount, panKnown, answers);
        }
        Payment saved = add(tx, person, job, DocType.RECEIPT, new Entry(jobId, null, "RECEIPT", method.name(), amount, 1,
                reference, null, null, today, pan, null, person.membershipId(), clock.instant()));
        Map<String, Object> after = new HashMap<>(Map.of("number", saved.number(), "method", saved.method(), "amount", amount));
        after.put("confirmed", answers.used());
        after.put("panGiven", pan == null ? null : true);
        audit.record(tx, person.tenantId(), person.membershipId(), "PAYMENT_TAKEN", "payment", saved.id(), null, after, null);
        return saved;
    }

    static String neededReason(Fields f) {
        String reason = f.address("reason", null, 500, Need.OPTIONAL);
        f.check();
        if (reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        return reason;
    }

    /** More than zero. */
    static BigDecimal amount(Fields f, String name) {
        BigDecimal amount = f.decimal(name, null, 12, 2, Need.REQUIRED);
        if (amount != null && amount.signum() == 0) {
            f.invalid(name);
        }
        return amount;
    }

    /** Takes the next number of this kind, as late as possible, and saves the entry with it. */
    Payment add(JdbcClient tx, Principal person, Job job, DocType type, Entry e) {
        String number = "%s/%s/%04d".formatted(type == DocType.RECEIPT ? "RCP" : "RFD", Numbering.financialYear(e.day()),
                numbering.next(tx, person.tenantId(), type, e.day()));
        return store.add(tx, person.tenantId(), new Entry(job.id(), number, e.kind(), e.method(), e.amount(), e.direction(),
                e.reference(), e.originalId(), e.reason(), e.day(), e.payerPan(), e.approvedBy(), e.by(), e.at()));
    }

    /** With the names a person reads. */
    public List<PaymentView> views(JdbcClient tx, List<Payment> payments) {
        Set<UUID> jobIds = payments.stream().map(Payment::jobId).collect(Collectors.toSet());
        Map<UUID, String> numbers = jobs.numbers(tx, jobIds);
        Map<UUID, UUID> customerOf = jobs.customers(tx, jobIds);
        Map<UUID, String> names = customers.names(tx, new HashSet<>(customerOf.values()));
        Map<UUID, String> people = members.names(tx, payments.stream().map(Payment::by).collect(Collectors.toSet()));
        return payments.stream().map(p -> {
            UUID customer = customerOf.get(p.jobId());
            return new PaymentView(p.id(), p.jobId(), numbers.get(p.jobId()), customer, names.get(customer), p.number(),
                    p.kind(), p.method(), p.amount(), p.direction(), p.reference(), p.originalId(), p.reason(), p.reversed(),
                    p.businessDate(), people.get(p.by()), p.at());
        }).toList();
    }

    public PaymentView.Taken taken(JdbcClient tx, Payment p) {
        return new PaymentView.Taken(views(tx, List.of(p)).getFirst(), jobs.balance(tx, p.jobId()));
    }
}
