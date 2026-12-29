package app.jewel.billing.internal;

import app.jewel.audit.Audit;
import app.jewel.billing.DocType;
import app.jewel.billing.internal.OldGoldStore.Details;
import app.jewel.billing.internal.OldGoldStore.Row;
import app.jewel.billing.internal.PaymentStore.Entry;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.pricing.OldGoldResult;
import app.jewel.pricing.Pricing;
import app.jewel.pricing.PricingException;
import app.jewel.rates.Rates;
import app.jewel.rates.TodayRate;
import app.jewel.setup.Carat;
import app.jewel.setup.Carats;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Old gold is a payment, not a discount: the bill and its GST stay as they are (FR-OLD-06). */
@Component
public class OldGold {

    private final Jobs jobs;
    private final Payments payments;
    private final OldGoldStore store;
    private final Rates rates;
    private final Carats carats;
    private final ShopDay days;
    private final Audit audit;
    private final Clock clock;

    OldGold(Jobs jobs, Payments payments, OldGoldStore store, Rates rates, Carats carats, ShopDay days, Audit audit,
            Clock clock) {
        this.jobs = jobs;
        this.payments = payments;
        this.store = store;
        this.rates = rates;
        this.carats = carats;
        this.days = days;
        this.audit = audit;
        this.clock = clock;
    }

    /** It may be worth more than what is left to pay. The extra is then owed to the customer (FR-OLD-07). */
    public OldGoldView.Taken take(JdbcClient tx, Principal person, Fields f) {
        UUID jobId = f.id("jobId", null);
        UUID caratId = f.id("caratId", null);
        String description = f.text("description", null, 200, Need.REQUIRED);
        BigDecimal gross = f.decimal("grossWeight", null, 9, 3, Need.REQUIRED);
        BigDecimal deduction = f.decimal("deductionWeight", new BigDecimal("0.000"), 9, 3, Need.REQUIRED);
        BigDecimal loss = f.decimal("lossPercent", new BigDecimal("0.00"), 3, 2, Need.REQUIRED);
        if (loss != null && loss.compareTo(new BigDecimal(100)) > 0) {
            f.invalid("lossPercent");
        }
        BigDecimal wanted = f.decimal("rate", null, 12, 2, Need.OPTIONAL);
        if (wanted != null && wanted.signum() == 0) {
            f.invalid("rate");
        }
        String reason = f.address("rateReason", null, 500, Need.OPTIONAL);
        Boolean confirmed = f.flag("confirmBigChange", false);
        f.check();
        if (wanted != null && person.role() != Role.OWNER) {
            throw new ApiException(403, "OWNER_ONLY");
        }
        Job job = jobs.lock(tx, jobId);
        MoneyRules.canReceive(job);
        if (!carats.find(tx, caratId).orElseThrow(ApiException::notFound).active()) {
            throw ApiException.invalidField("caratId");
        }
        TodayRate today = rates.today(tx, person.tenantId(), caratId);
        boolean changed = wanted != null && wanted.compareTo(today.rate()) != 0;
        if (changed && reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        if (changed && !confirmed && Rates.unusual(today.rate(), wanted)) {
            throw new ApiException(422, "RATE_UNUSUAL", Map.of("lastRate", today.rate()));
        }
        BigDecimal rate = changed ? wanted : today.rate();
        OldGoldResult worth = worth(gross, deduction, loss, rate);
        Payment saved = payments.add(tx, person, job, DocType.RECEIPT, new Entry(jobId, null, "RECEIPT", "OLD_GOLD",
                worth.value(), 1, null, null, null, days.today(tx, person.tenantId()), null, null, person.membershipId(),
                clock.instant()));
        Details gold = new Details(description, caratId, gross, deduction, worth.netWeight(), loss, worth.payableWeight(),
                today.id(), today.rate(), rate, changed ? reason : null, changed ? person.membershipId() : null, worth.value());
        store.add(tx, person.tenantId(), saved.id(), gold);
        Map<String, Object> after = new HashMap<>(Map.of("number", saved.number(), "grossWeight", gross,
                "payableWeight", worth.payableWeight(), "value", worth.value(), "rate", rate));
        if (changed) {
            after.put("dayRate", today.rate());
        }
        audit.record(tx, person.tenantId(), person.membershipId(), "OLD_GOLD_TAKEN", "payment", saved.id(), null, after,
                gold.rateReason());
        return new OldGoldView.Taken(views(tx, List.of(new Row(saved, gold))).getFirst(), jobs.balance(tx, jobId));
    }

    private static OldGoldResult worth(BigDecimal gross, BigDecimal deduction, BigDecimal loss, BigDecimal rate) {
        OldGoldResult worth;
        try {
            worth = Pricing.priceOldGold(gross, deduction, loss, rate);
        } catch (PricingException e) {
            throw new ApiException(400, e.code());
        }
        if (worth.value().signum() == 0) {
            throw new ApiException(400, "WEIGHT_INVALID");
        }
        if (worth.value().compareTo(new BigDecimal("999999999999.99")) > 0) {
            throw ApiException.invalidField("grossWeight");
        }
        return worth;
    }

    public List<OldGoldView> views(JdbcClient tx, List<Row> rows) {
        Map<UUID, Carat> all = carats.all(tx).stream().collect(Collectors.toMap(Carat::id, Function.identity()));
        Map<UUID, PaymentView> paid = payments.views(tx, rows.stream().map(Row::payment).toList()).stream()
                .collect(Collectors.toMap(PaymentView::id, Function.identity()));
        return rows.stream().map(row -> {
            PaymentView p = paid.get(row.payment().id());
            Details g = row.gold();
            return new OldGoldView(p.id(), p.jobId(), p.jobNumber(), p.customerId(), p.customerName(), p.number(),
                    p.businessDate(), g.description(), g.caratId(), all.get(g.caratId()).code(), g.grossWeight(),
                    g.deductionWeight(), g.netWeight(), g.lossPercent(), g.payableWeight(), g.dayRate(), g.rate(),
                    g.rateReason(), g.value(), p.reversed());
        }).toList();
    }
}
