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
import java.util.ArrayList;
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

    /** What came in and was not given back. */
    public BigDecimal net(JdbcClient tx, UUID jobId) {
        return jobs.balance(tx, jobId).netPayments();
    }

    /**
     * The owner decides how much goes back (FR-ORD-15). What is refunded is taken from the newest payments
     * first. With nothing received both amounts may be left out, but other amounts are refused: that screen is old.
     */
    public BigDecimal settleCancelled(JdbcClient tx, Principal person, Job job, Fields f, String reason) {
        BigDecimal received = net(tx, job.id());
        Need need = received.signum() == 0 ? Need.OPTIONAL : Need.REQUIRED;
        BigDecimal back = f.decimal("refundAmount", null, 12, 2, need);
        BigDecimal kept = f.decimal("keepAmount", null, 12, 2, need);
        Money method = back == null || back.signum() == 0 ? null : f.choice("refundMethod", null, Money.class);
        if (orNothing(back).add(orNothing(kept)).compareTo(received) != 0) {
            f.invalid("refundAmount");
            f.invalid("keepAmount");
        }
        f.check();
        if (method != null) {
            refund(tx, person, job, null, back, method.name(), reason);
        }
        return orNothing(kept);
    }

    private static BigDecimal orNothing(BigDecimal amount) {
        return amount == null ? new BigDecimal("0.00") : amount;
    }

    /** Gives back what is owed to the customer, beginning with this payment. */
    public PaymentView.Corrected refund(JdbcClient tx, Principal person, UUID id, Fields f) {
        BigDecimal amount = amount(f, "amount");
        Money method = f.choice("method", null, Money.class);
        String reason = neededReason(f);
        Job job = lockJobOf(tx, id);
        Payment chosen = store.find(tx, id).orElseThrow();
        if (!chosen.receipt() || chosen.reversed()) {
            throw MoneyRules.stepNotAllowed();
        }
        BigDecimal owed = jobs.balance(tx, job.id()).due().negate();
        if (amount.compareTo(owed) > 0 || amount.compareTo(net(tx, job.id())) > 0) {
            throw new ApiException(422, "REFUND_TOO_HIGH", Map.of("most", owed.min(net(tx, job.id())).max(BigDecimal.ZERO).setScale(2)));
        }
        return corrected(tx, job, refund(tx, person, job, id, amount, method.name(), reason));
    }

    /**
     * One entry for each payment that money is taken from: first the one with {@code firstId}, when there is one, and then
     * the newest first. There must be enough. The job is locked.
     */
    List<Payment> refund(JdbcClient tx, Principal person, Job job, UUID firstId, BigDecimal amount, String method, String reason) {
        List<Payment> all = store.ofJob(tx, job.id());
        Map<UUID, BigDecimal> left = new HashMap<>();
        all.stream().filter(p -> p.receipt() && !p.reversed()).forEach(p -> left.put(p.id(), p.amount()));
        all.stream().filter(p -> p.refund() && !p.reversed())
                .forEach(p -> left.computeIfPresent(p.originalId(), (k, v) -> v.subtract(p.amount())));
        List<UUID> order = new ArrayList<>(all.stream().map(Payment::id).filter(left::containsKey).toList());
        if (firstId != null) {
            order.remove(firstId);
            order.addFirst(firstId);
        }
        LocalDate today = days.today(tx, person.tenantId());
        List<Payment> out = new ArrayList<>();
        BigDecimal open = amount;
        for (UUID from : order) {
            BigDecimal part = open.min(left.get(from));
            if (part.signum() > 0) {
                out.add(correct(tx, person, job, "REFUND", from, method, part, -1, reason, today));
                open = open.subtract(part);
            }
        }
        if (open.signum() != 0) {
            throw new IllegalStateException("Refund without enough payments");
        }
        return out;
    }

    /** Cancels one entry in full. After an order was cancelled only a refund can be, so that the customer never owes anything. */
    public PaymentView.Corrected reverse(JdbcClient tx, Principal person, UUID id, Fields f) {
        String reason = neededReason(f);
        Job job = lockJobOf(tx, id);
        Payment wrong = store.find(tx, id).orElseThrow();
        if (wrong.reversed()) {
            throw new ApiException(409, "ALREADY_REVERSED");
        }
        if (!wrong.refund() && (!wrong.receipt() || job.status().equals("CANCELLED"))) {
            throw MoneyRules.stepNotAllowed();
        }
        if (store.ofJob(tx, job.id()).stream().anyMatch(p -> p.refund() && !p.reversed() && id.equals(p.originalId()))) {
            throw new ApiException(409, "HAS_REFUND");
        }
        return corrected(tx, job, List.of(correct(tx, person, job, "REVERSAL", id, wrong.method(), wrong.amount(),
                -wrong.direction(), reason, days.today(tx, person.tenantId()))));
    }

    /** The payment is read again after this: it may have been corrected while this call waited. */
    private Job lockJobOf(JdbcClient tx, UUID paymentId) {
        return jobs.lock(tx, store.find(tx, paymentId).orElseThrow(ApiException::notFound).jobId());
    }

    private Payment correct(JdbcClient tx, Principal person, Job job, String kind, UUID originalId, String method,
            BigDecimal amount, int direction, String reason, LocalDate today) {
        Payment saved = add(tx, person, job, DocType.REFUND, new Entry(job.id(), null, kind, method, amount, direction, null,
                originalId, reason, today, null, person.membershipId(), person.membershipId(), clock.instant()));
        audit.record(tx, person.tenantId(), person.membershipId(), kind.equals("REFUND") ? "REFUNDED" : "PAYMENT_REVERSED",
                "payment", saved.id(), null, Map.of("number", saved.number(), "method", method, "amount", amount,
                        "originalId", originalId), reason);
        return saved;
    }

    private PaymentView.Corrected corrected(JdbcClient tx, Job job, List<Payment> made) {
        return new PaymentView.Corrected(views(tx, made), jobs.balance(tx, job.id()));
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
