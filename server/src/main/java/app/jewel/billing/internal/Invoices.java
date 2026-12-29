package app.jewel.billing.internal;

import app.jewel.audit.Audit;
import app.jewel.billing.BillItem;
import app.jewel.billing.BillSource;
import app.jewel.billing.DocType;
import app.jewel.billing.Numbering;
import app.jewel.billing.internal.Bill.CustomerCopy;
import app.jewel.billing.internal.Bill.ItemCopy;
import app.jewel.billing.internal.Bill.Line;
import app.jewel.billing.internal.Bill.ShopCopy;
import app.jewel.customers.Customers;
import app.jewel.customers.Customers.BillCustomer;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.PriceView;
import app.jewel.pricing.InvoiceTotals;
import app.jewel.pricing.Pricing;
import app.jewel.pricing.TaxGroup;
import app.jewel.setup.Members;
import app.jewel.setup.ShopSettings;
import app.jewel.setup.ShopSettings.BillShop;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Issues bills (LLD 7.4). A bill is never changed afterwards. */
@Component
public class Invoices {

    private static final BigDecimal NOTHING = new BigDecimal("0.00");

    /** An item with its new price, for TOTAL_CHANGED. */
    private record NewPrice(UUID id, PriceView price) {
    }

    private final Jobs jobs;
    private final Map<String, BillSource> sources;
    private final InvoiceStore store;
    private final PaymentStore paymentStore;
    private final Payments payments;
    private final Customers customers;
    private final ShopSettings settings;
    private final Members members;
    private final ShopDay days;
    private final Audit audit;
    private final Clock clock;
    private final Numbering numbering = new Numbering();

    Invoices(Jobs jobs, List<BillSource> sources, InvoiceStore store, PaymentStore paymentStore, Payments payments,
            Customers customers, ShopSettings settings, Members members, ShopDay days, Audit audit, Clock clock) {
        this.jobs = jobs;
        this.sources = sources.stream().collect(Collectors.toMap(BillSource::jobType, Function.identity()));
        this.store = store;
        this.paymentStore = paymentStore;
        this.payments = payments;
        this.customers = customers;
        this.settings = settings;
        this.members = members;
        this.days = days;
        this.audit = audit;
        this.clock = clock;
    }

    public UUID issue(JdbcClient tx, Principal person, Fields f) {
        UUID jobId = f.id("jobId", null);
        BigDecimal expected = f.decimal("expectedTotal", null, 12, 2, Need.REQUIRED);
        String pan = f.code("customerPan", null, Patterns.PAN, Need.OPTIONAL);
        Acknowledged answers = Acknowledged.read(f, "ADDRESS_NEEDED", "PAN_NEEDED");
        f.check();
        Job job = jobs.lock(tx, jobId);
        List<Bill> earlier = store.ofJob(tx, jobId);
        if (earlier.stream().anyMatch(Bill::active)) {
            throw new ApiException(409, "BILL_ACTIVE");
        }
        BillSource source = sources.get(job.type());
        if (source == null) {
            throw new ApiException(409, "NOT_READY");
        }
        settings.hold(tx);
        LocalDate today = days.today(tx, person.tenantId());
        List<BillItem> items = source.items(tx, person, job, today);
        InvoiceTotals totals = Pricing.invoiceTotals(items.stream().map(i -> i.price().result()).toList());
        if (totals.total().compareTo(expected) != 0) {
            throw new ApiException(409, "TOTAL_CHANGED", Map.of("total", totals.total(),
                    "items", items.stream().map(i -> new NewPrice(i.itemId(), PriceView.of(i.price()))).toList()));
        }
        BillShop shop = settings.forBill(tx);
        BillCustomer customer = customers.forBill(tx, job.customerId());
        boolean registered = shop.gstin() != null;
        if (registered) {
            completeForGst(items, customer, answers);
        }
        String panOnBill = customer.pan() != null ? customer.pan() : pan;
        MoneyRules.panWhenNeeded(settings.limits(tx), totals.total(), panOnBill != null, answers);

        String year = Numbering.financialYear(today);
        String number = "%s/%s/%04d".formatted(shop.billPrefix(), year,
                numbering.next(tx, person.tenantId(), DocType.INVOICE, today));
        Bill bill = new Bill(null, jobId, number, "ISSUED", registered ? "TAX_INVOICE" : "INVOICE", today,
                today.plusDays(shop.dueDays()),
                new ShopCopy(shop.legalName(), shop.address(), shop.stateCode(), shop.phone(), shop.email(), shop.gstin(),
                        shop.pan(), shop.upiId(), shop.billTerms()),
                new CustomerCopy(customer.id(), customer.name(), customer.address(), customer.deliveryAddress(),
                        customer.stateCode(), customer.mobile(), registered ? customer.gstin() : null, panOnBill),
                shop.stateCode(), false, totals.taxable(), totals.cgst(), totals.sgst(), totals.roundOff(), totals.total(),
                earlier.isEmpty() ? null : earlier.getFirst().id(), person.membershipId(), clock.instant(), null, null, null);
        UUID id = store.add(tx, person.tenantId(), year, bill, lines(items, registered));
        Map<String, Object> after = new HashMap<>(Map.of("number", number, "total", totals.total()));
        after.put("confirmed", answers.used());
        after.put("panGiven", pan == null ? null : true);
        audit.record(tx, person.tenantId(), person.membershipId(), "BILL_ISSUED", "invoice", id, null, after, null);
        return id;
    }

    /** Its number stays used. The payments belong to the job, so they count towards the next bill (FR-INV-05, 07). */
    public void cancel(JdbcClient tx, Principal person, UUID id, Fields f) {
        String reason = Payments.neededReason(f);
        UUID jobId = store.find(tx, id).orElseThrow(ApiException::notFound).jobId();
        UUID customer = jobs.lock(tx, jobId).customerId();
        Bill bill = store.find(tx, id).orElseThrow();
        if (!bill.active()) {
            throw MoneyRules.stepNotAllowed();
        }
        if (customers.hidden(tx, customer)) {
            throw new ApiException(409, "CUSTOMER_HIDDEN");
        }
        LocalDate last = bill.invoiceDate().plusDays(settings.forBill(tx).cancelDays());
        if (days.today(tx, person.tenantId()).isAfter(last)) {
            throw new ApiException(409, "CANCEL_TIME_OVER", Map.of("date", last));
        }
        if (!store.cancel(tx, id, reason, person.membershipId(), clock.instant())) {
            throw MoneyRules.stepNotAllowed();
        }
        audit.record(tx, person.tenantId(), person.membershipId(), "BILL_CANCELLED", "invoice", id,
                Map.of("status", "ISSUED"), Map.of("status", "CANCELLED", "number", bill.number(), "total", bill.total()), reason);
    }

    /** A tax invoice shows an HSN code for each line, and the customer's address (FR-INV-09). */
    private static void completeForGst(List<BillItem> items, BillCustomer customer, Acknowledged answers) {
        List<String> without = items.stream().filter(i -> i.hsn() == null).map(BillItem::name).distinct().toList();
        if (!without.isEmpty()) {
            throw new ApiException(409, "HSN_MISSING", Map.of("categories", without));
        }
        if (customer.address() == null) {
            answers.ask("ADDRESS_NEEDED", true, Map.of());
        }
    }

    /** One line for each GST rate of an item. Its discount is already taken off each of them, and is named on the first. */
    private static List<Line> lines(List<BillItem> items, boolean registered) {
        List<Line> out = new ArrayList<>();
        for (BillItem i : items) {
            ItemCopy copy = new ItemCopy(i.itemId(), i.name(), i.nameKn(), i.carat(), i.fineness(), i.huid(),
                    PriceView.of(i.price()));
            BigDecimal discount = i.price().result().discount();
            for (TaxGroup g : i.price().result().taxGroups()) {
                out.add(new Line(out.size() + 1, i.price().id(), registered ? i.hsn() : null, description(i), copy, discount,
                        g.rate().setScale(2), g.taxable(), g.cgst(), g.sgst(), g.taxable().add(g.cgst()).add(g.sgst())));
                discount = NOTHING;
            }
        }
        return out;
    }

    private static String description(BillItem i) {
        return i.description() == null || i.description().isBlank() ? i.name() : i.description();
    }

    public BillView view(JdbcClient tx, UUID id) {
        Bill b = store.find(tx, id).orElseThrow(ApiException::notFound);
        Map<UUID, String> people = members.names(tx, java.util.stream.Stream.of(b.issuedBy(), b.cancelledBy())
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        CustomerCopy c = b.customer();
        List<BillView.Line> lines = store.lines(tx, id).stream().map(l -> {
            ItemCopy i = l.item();
            return new BillView.Line(l.lineNo(), i.itemId(), i.name(), i.nameKn(), l.description(), l.hsn(), 1, i.carat(),
                    i.fineness(), i.huid(), i.price(), l.discount(), l.gstRate(), l.taxableValue(), l.cgst(), l.sgst(), l.total());
        }).toList();
        return new BillView(b.id(), b.jobId(), jobs.numbers(tx, Set.of(b.jobId())).get(b.jobId()), b.number(), b.status(),
                b.title(), b.invoiceDate(), b.dueDate(), b.shop(),
                new BillView.Customer(c.id(), c.name(), c.address(), c.deliveryAddress(), c.stateCode(), c.mobile(), c.gstin()),
                b.placeOfSupply(), b.reverseCharge(), lines, b.taxableValue(), b.cgst(), b.sgst(), b.roundOff(), b.total(),
                RupeesInWords.of(b.total()), b.replacesId(), people.get(b.issuedBy()), b.issuedAt(), b.cancelledAt(),
                b.cancelledBy() == null ? null : people.get(b.cancelledBy()), b.cancelReason(),
                payments.views(tx, paymentStore.ofJob(tx, b.jobId())), jobs.balance(tx, b.jobId()));
    }

    public List<BillView.Row> rows(JdbcClient tx, List<Bill> bills) {
        Map<UUID, String> numbers = jobs.numbers(tx, bills.stream().map(Bill::jobId).collect(Collectors.toSet()));
        return bills.stream().map(b -> new BillView.Row(b.id(), b.jobId(), numbers.get(b.jobId()), b.number(), b.invoiceDate(),
                b.customer().name(), b.total(), b.status())).toList();
    }
}
