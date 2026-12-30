package app.jewel.orders.internal;

import app.jewel.jobs.PriceView;
import app.jewel.audit.Audit;
import app.jewel.billing.Bills;
import app.jewel.billing.DocType;
import app.jewel.billing.JobMoney;
import app.jewel.billing.Numbering;
import app.jewel.customers.Customers;
import app.jewel.jobs.Calculations;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Price;
import app.jewel.jobs.PriceInput;
import app.jewel.jobs.Work;
import app.jewel.orders.internal.ChargeRules.Discount;
import app.jewel.platform.StartWork;
import app.jewel.pricing.TaxRates;
import app.jewel.rates.Rates;
import app.jewel.rates.TodayRate;
import app.jewel.setup.ItemTax;
import app.jewel.setup.Members;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Every change of an order (LLD 7.1). Each method runs in the caller's transaction and first locks the job, so an order
 * has one writer at a time.
 */
@Component
public class Orders {

    static final String TYPE = "ORDER";
    private static final Pattern STATUS = Pattern.compile("PENDING|IN_PROGRESS|QUALITY_CHECK|READY|CANCELLED");
    private static final String DRAFT = "DRAFT";
    private static final String BOOKED = "BOOKED";
    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String READY = "READY";
    private static final String DELIVERED = "DELIVERED";
    private static final String CANCELLED = "CANCELLED";

    /** When an item may be changed: while the order is being made, and for some calls also earlier or later. */
    private enum When { BOOKED_ONLY, ALSO_DELIVERED, ALWAYS }

    private final Jobs jobs;
    private final Bills bills;
    private final JobMoney money;
    private final ItemStore store;
    private final Calculations calculations;
    private final ChargeRules rules;
    private final ShopLists lists;
    private final Rates rates;
    private final ItemTax tax;
    private final Customers customers;
    private final StartWork startWork;
    private final Work work;
    private final Members members;
    private final ShopDay days;
    private final Audit audit;
    private final Clock clock;
    private final Numbering numbering = new Numbering();

    Orders(Jobs jobs, Bills bills, JobMoney money, ItemStore store, Calculations calculations, ChargeRules rules, ShopLists lists, Rates rates,
            ItemTax tax, Customers customers, StartWork startWork, Work work, Members members, ShopDay days, Audit audit, Clock clock) {
        this.jobs = jobs;
        this.bills = bills;
        this.money = money;
        this.store = store;
        this.calculations = calculations;
        this.rules = rules;
        this.lists = lists;
        this.rates = rates;
        this.tax = tax;
        this.customers = customers;
        this.startWork = startWork;
        this.work = work;
        this.members = members;
        this.days = days;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- Drafts

    public UUID create(JdbcClient tx, Principal person, Fields f) {
        UUID customer = f.id("customerId", null);
        ItemReader reader = lists.reader(tx);
        List<ItemRequest> wanted = f.list("items", 1, ShopLists.MOST_ITEMS).stream().map(i -> {
            i.refuse("id");
            return reader.forOrder(i, null, null);
        }).toList();
        f.check();
        startWork.requireCanStartWork(tx, person.tenantId());
        customers.requireOpen(tx, customer);
        LocalDate today = days.today(tx, person.tenantId());
        wanted.forEach(w -> ItemReader.checkDate(w.promisedOn(), null, today));
        List<Price> prices = atTodaysRates(tx, person, wanted);
        checkRules(tx, person, null, wanted, prices);

        Job job = jobs.create(tx, person.tenantId(), TYPE, customer, DRAFT, person.membershipId());
        for (int i = 0; i < wanted.size(); i++) {
            add(tx, person, job.id(), i + 1, wanted.get(i), prices.get(i), null);
        }
        jobs.save(tx, job.withTotal(calculations.total(prices)));
        jobs.step(tx, person.tenantId(), job.id(), null, null, DRAFT, null, person.membershipId());
        return job.id();
    }

    /** Items with an ID are changed, the others added, and those left out removed. Every price is today's. */
    public void changeDraft(JdbcClient tx, Principal person, UUID orderId, Fields f) {
        Open open = open(tx, orderId);
        UUID customer = f.id("customerId", open.job.customerId());
        int version = f.version();
        List<ItemRequest> wanted = readDraftItems(tx, f, open);
        f.check();
        requireVersion(version, open.job.version());
        requireStatus(open.job, DRAFT);
        if (!customer.equals(open.job.customerId())) {
            customers.requireOpen(tx, customer);
        }
        LocalDate today = days.today(tx, person.tenantId());
        wanted.forEach(w -> ItemReader.checkDate(w.promisedOn(), w.id() == null ? null : open.item(w.id()).promisedOn(), today));
        List<Price> prices = atTodaysRates(tx, person, wanted);
        checkRules(tx, person, open, wanted, prices);

        boolean changed = !customer.equals(open.job.customerId());
        Set<UUID> kept = new HashSet<>();
        int line = open.items.stream().mapToInt(Item::lineNo).max().orElse(0);
        for (int i = 0; i < wanted.size(); i++) {
            ItemRequest w = wanted.get(i);
            if (w.id() == null) {
                add(tx, person, orderId, ++line, w, prices.get(i), null);
                changed = true;
            } else {
                kept.add(w.id());
                Item now = open.item(w.id());
                Item next = now.with(w).withOwnersDiscount(owners(person, open, now, w.price()));
                changed |= change(tx, now, withEstimate(tx, person, open, next, prices.get(i), w.reason()));
            }
        }
        for (Item left : open.active()) {
            if (!kept.contains(left.id())) {
                changed |= change(tx, left, left.withStatus(CANCELLED));
            }
        }
        if (changed) {
            jobs.save(tx, open.job.withCustomer(customer).withTotal(calculations.total(prices)));
        }
    }

    private List<ItemRequest> readDraftItems(JdbcClient tx, Fields f, Open open) {
        if (!f.sent("items")) {
            return open.active().stream().map(i -> asItIs(i, open.price(i).input())).toList();
        }
        ItemReader reader = lists.reader(tx);
        Set<UUID> seen = new HashSet<>();
        List<ItemRequest> out = new ArrayList<>();
        for (Fields i : f.list("items", 1, ShopLists.MOST_ITEMS)) {
            UUID id = i.id("id", null, Need.OPTIONAL);
            if (id != null && !seen.add(id)) {
                i.invalid("id");
            }
            Item now = id == null ? null : open.active().stream().filter(x -> x.id().equals(id)).findFirst()
                    .orElseThrow(ApiException::notFound);
            out.add(reader.forOrder(i, now, now == null ? null : open.price(now).input()));
        }
        return out;
    }

    private static ItemRequest asItIs(Item i, PriceInput price) {
        return new ItemRequest(i.id(), i.categoryId(), i.caratId(), i.description(), i.designNotes(), i.promisedOn(), price,
                Charges.of(price), null);
    }

    // -------------------------------------------------------------- Booking

    /** Locks today's rates. {@code expectedTotal} is what the customer agreed to. */
    public void confirm(JdbcClient tx, Principal person, UUID orderId, Fields f) {
        int version = f.version();
        BigDecimal expected = f.decimal("expectedTotal", null, 12, 2, Need.REQUIRED);
        f.check();
        Open open = open(tx, orderId);
        requireVersion(version, open.job.version());
        requireStatus(open.job, DRAFT);
        startWork.requireCanStartWork(tx, person.tenantId());
        List<Item> items = open.active();
        List<Price> prices = atTodaysRates(tx, person, items.stream().map(i -> asItIs(i, open.price(i).input())).toList());
        rules.checkDiscount(tx, person.role(), open.discounts(), IntStream.range(0, items.size())
                .mapToObj(i -> new Discount(prices.get(i).result().discount(), items.get(i).ownersDiscount())).toList(), false);
        BigDecimal total = calculations.total(prices);
        if (total.compareTo(expected) != 0) {
            throw new ApiException(409, "TOTAL_CHANGED", Map.of("total", total, "items", IntStream.range(0, items.size())
                    .mapToObj(i -> new NewPrice(items.get(i).id(), PriceView.of(prices.get(i)))).toList()));
        }
        Instant now = clock.instant();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            Price price = prices.get(i);
            change(tx, item, withEstimate(tx, person, open, item, price, null).locked(price.rate(), price.rateId(), now));
        }
        // The number is taken last, so that others wait for it only a moment, and a refusal above never holds it.
        String number = "ORD-" + numbering.next(tx, person.tenantId(), DocType.ORDER, "ALL");
        jobs.save(tx, open.job.withStatus(BOOKED).withTotal(total)
                .booked(number, days.today(tx, person.tenantId()), now));
        jobs.step(tx, person.tenantId(), orderId, null, DRAFT, BOOKED, null, person.membershipId());
        audit.record(tx, person.tenantId(), person.membershipId(), "ORDER_BOOKED", "job", orderId, null,
                Map.of("number", number, "total", total), null);
    }

    /** Part of the TOTAL_CHANGED answer. */
    private record NewPrice(UUID id, PriceView price) {
    }

    // -------------------------------------------------------- Booked orders

    /** Adds one item at today's rate, which is locked at once. */
    public void addItem(JdbcClient tx, Principal person, UUID orderId, Fields f) {
        Open open = open(tx, orderId); // first, so that an order of another shop is simply not found
        int version = f.version();
        ItemRequest wanted = lists.reader(tx).forOrder(f, null, null);
        f.check();
        bills.requireNone(tx, orderId);
        requireVersion(version, open.job.version());
        requireStatus(open.job, BOOKED, IN_PROGRESS, READY);
        if (open.active().size() >= ShopLists.MOST_ITEMS) {
            throw ApiException.invalidField("items");
        }
        ItemReader.checkDate(wanted.promisedOn(), null, days.today(tx, person.tenantId()));
        Price price = atTodaysRates(tx, person, List.of(wanted)).getFirst();
        rules.checkCharges(tx, person.role(), wanted.usual(), wanted.price(), wanted.reason());
        List<Discount> discounts = new ArrayList<>(open.discounts());
        discounts.add(new Discount(price.result().discount(), false));
        rules.checkDiscount(tx, person.role(), open.discounts(), discounts, discountTyped(wanted.price(), null));
        int line = open.items.stream().mapToInt(Item::lineNo).max().orElse(0) + 1;
        Item added = add(tx, person, orderId, line, wanted, price, new TodayRate(price.rateId(), price.rate()));
        open.items.add(added);
        open.prices.put(added.estimateId(), price);
        settle(tx, person, open);
        audit.record(tx, person.tenantId(), person.membershipId(), "ITEM_ADDED", "order_item", added.id(), null,
                Map.of("lineNo", line, "total", price.result().total()), wanted.reason());
    }

    /** Notes, date and hallmark code. None of them can change the price. */
    public void changeDetails(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.ALWAYS, (open, now) -> {
            Item next = now.withDetails(ItemReader.description(f, now), ItemReader.designNotes(f, now),
                    ItemReader.promisedOn(f, now), ItemReader.huid(f, now));
            f.check();
            if (open.job.status().equals(DELIVERED)
                    && !(Objects.equals(next.designNotes(), now.designNotes()) && Objects.equals(next.promisedOn(), now.promisedOn()))) {
                throw stepNotAllowed();
            }
            ItemReader.checkDate(next.promisedOn(), now.promisedOn(), days.today(tx, person.tenantId()));
            return next.equals(now) ? null : next;
        });
    }

    /** Another estimate at the locked rate. The earlier ones stay. */
    public void estimate(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.BOOKED_ONLY, (open, now) -> {
            if (now.ready()) {
                throw stepNotAllowed();
            }
            Price was = open.price(now);
            Price next = nextPrice(tx, person, open, now, f);
            Item changed = withEstimate(tx, person, open, now.withOwnersDiscount(owners(person, open, now, next.input())), next,
                    next.changeReason());
            if (changed.equals(now)) {
                return null;
            }
            audit.record(tx, person.tenantId(), person.membershipId(), "ESTIMATE_CHANGED", "order_item", itemId,
                    Map.of("total", was.result().total()), Map.of("total", next.result().total()), next.changeReason());
            return changed;
        });
    }

    /** Reads weights and charges, prices them at the locked rate and checks who may do this. Saves nothing. */
    private Price nextPrice(JdbcClient tx, Principal person, Open open, Item now, Fields f) {
        PriceInput was = open.price(now).input();
        PriceInput wanted = ItemReader.price(f, was, Charges.of(was));
        String reason = ItemReader.reason(f);
        f.check();
        TaxRates gst = tax.jewellery(tx, days.today(tx, person.tenantId()));
        Price next = calculations.price(wanted, now.lockedRateId(), now.lockedRate(), gst, reason);
        rules.checkCharges(tx, person.role(), Charges.of(was), wanted, reason);
        List<Discount> after = open.active().stream().map(i -> i != now ? open.discount(i)
                : new Discount(next.result().discount(), owners(person, open, now, wanted))).toList();
        rules.checkDiscount(tx, person.role(), open.discounts(), after, discountTyped(wanted, was));
        return next;
    }

    public void cancelItem(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.BOOKED_ONLY, (open, now) -> {
            String reason = neededReason(f);
            if (open.active().size() == 1) {
                throw new ApiException(409, "LAST_ITEM");
            }
            work.give(tx, person.tenantId(), orderId, itemId, null, person.membershipId());
            jobs.step(tx, person.tenantId(), orderId, itemId, now.status(), CANCELLED, null, person.membershipId());
            audit.record(tx, person.tenantId(), person.membershipId(), "ITEM_CANCELLED", "order_item", itemId,
                    Map.of("status", now.status()), Map.of("status", CANCELLED), reason);
            return now.cancelledWith(reason);
        });
    }

    /** From a draft up to the moment before it is handed over. Once money was received, the owner decides what happens to it. */
    public void cancelOrder(JdbcClient tx, Principal person, UUID orderId, Fields f) {
        int version = f.version();
        String reason = neededReason(f);
        Open open = open(tx, orderId);
        requireVersion(version, open.job.version());
        requireStatus(open.job, DRAFT, BOOKED, IN_PROGRESS, READY);
        bills.requireNone(tx, orderId);
        BigDecimal received = money.net(tx, orderId);
        if (received.signum() != 0 && person.role() != Role.OWNER) {
            throw new ApiException(403, "OWNER_ONLY");
        }
        BigDecimal kept = money.settleCancelled(tx, person, open.job, f, reason);
        for (Item i : open.active()) {
            change(tx, i, i.cancelledWith(reason));
            jobs.step(tx, person.tenantId(), orderId, i.id(), i.status(), CANCELLED, null, person.membershipId());
        }
        work.endAll(tx, orderId);
        BigDecimal nothing = new BigDecimal("0.00");
        jobs.save(tx, open.job.closed(CANCELLED, reason, clock.instant()).withTotal(nothing).withRetained(kept));
        jobs.step(tx, person.tenantId(), orderId, null, open.job.status(), CANCELLED, null, person.membershipId());
        audit.record(tx, person.tenantId(), person.membershipId(), "ORDER_CANCELLED", "job", orderId,
                Map.of("status", open.job.status(), "total", open.job.estimateTotal()),
                Map.of("status", CANCELLED, "total", nothing, "refunded", received.subtract(kept), "kept", kept), reason);
    }

    private static String neededReason(Fields f) {
        String reason = ItemReader.reason(f);
        f.check();
        if (reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        return reason;
    }

    /** Gives the item as it should be, or null when nothing changed. */
    private interface ItemChange {
        Item apply(Open open, Item now);
    }

    /**
     * The only way to change one item. It locks the order, checks that no bill is active, checks the item's version, runs the change, and then sets the
     * order's status and total from all its items. The version of the order goes up only when one of these two changes,
     * and with every change of a draft, which is also saved as a whole.
     */
    private void changeItem(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f, When when,
            ItemChange change) {
        int version = f.version();
        f.check();
        Open open = open(tx, orderId);
        Item now = open.item(itemId);
        requireHis(tx, person, itemId); // again: somebody may have taken it away while this call waited
        bills.requireNone(tx, orderId);
        requireVersion(version, now.version());
        boolean draft = open.job.status().equals(DRAFT);
        boolean delivered = open.job.status().equals(DELIVERED);
        if (delivered && (when == When.ALSO_DELIVERED || when == When.ALWAYS)) {
            if (person.role() != Role.OWNER) {
                throw new ApiException(403, "OWNER_ONLY"); // the customer has the ornament and the old bill
            }
        } else if (!draft || when != When.ALWAYS) {
            requireStatus(open.job, BOOKED, IN_PROGRESS, READY);
        }
        if (now.cancelled()) {
            throw stepNotAllowed();
        }
        Item next = change.apply(open, now);
        if (next == null) {
            return;
        }
        if (!store.change(tx, next)) {
            throw ApiException.versionChanged();
        }
        open.items.set(open.items.indexOf(now), next);
        if (draft) {
            jobs.save(tx, open.job); // an older screen with the whole draft must not undo this
        } else {
            settle(tx, person, open);
        }
    }

    /** Sets the status and total of a booked order from its items. */
    private void settle(JdbcClient tx, Principal person, Open open) {
        String status = open.job.status().equals(DELIVERED) ? DELIVERED : Steps.orderAfter(open.items.stream().map(Item::status).toList(), open.job.status());
        BigDecimal total = calculations.total(open.active().stream().map(open::price).toList());
        if (status.equals(open.job.status()) && total.compareTo(open.job.estimateTotal()) == 0) {
            return;
        }
        jobs.save(tx, open.job.withStatus(status).withTotal(total));
        if (!status.equals(open.job.status())) {
            jobs.step(tx, person.tenantId(), open.job.id(), null, open.job.status(), status, null, person.membershipId());
        }
    }

    // ------------------------------------------------------ Goldsmith work

    /** {@code goldsmithId} null takes the item back. Whoever had it loses it in the same moment. */
    public void assign(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.BOOKED_ONLY, (open, now) -> {
            UUID next = f.id("goldsmithId", null, Need.OPTIONAL);
            if (!f.sent("goldsmithId")) {
                f.invalid("goldsmithId");
            }
            f.check();
            if (now.ready()) {
                throw stepNotAllowed();
            }
            if (next != null) {
                members.requireActiveGoldsmith(tx, next);
            }
            UUID had = work.goldsmiths(tx, List.of(itemId)).get(itemId);
            if (Objects.equals(had, next)) {
                return null;
            }
            work.give(tx, person.tenantId(), orderId, itemId, next, person.membershipId());
            audit.record(tx, person.tenantId(), person.membershipId(), "WORK_GIVEN", "order_item", itemId, given(had),
                    given(next), null);
            return now; // the version still goes up, so that two people cannot both give it away
        });
    }

    private static Map<String, Object> given(UUID goldsmith) {
        Map<String, Object> out = new HashMap<>();
        out.put("goldsmithId", goldsmith);
        return out;
    }

    /** A step, a note, or both. Goldsmiths may do this only for an item they have now. */
    public void progress(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.BOOKED_ONLY, (open, now) -> {
            String next = f.matching("newStatus", null, STATUS, Need.OPTIONAL);
            String note = f.address("note", null, 1000, Need.OPTIONAL);
            f.check();
            // READY needs the final weights, and cancelling a reason, so both have their own call.
            if (next != null && (next.equals(READY) || next.equals(CANCELLED)
                    || !Steps.item(now.status(), next, person.role()))) {
                throw stepNotAllowed();
            }
            if (note == null && (next == null || now.status().equals("QUALITY_CHECK"))) {
                throw new ApiException(422, "NOTE_NEEDED");
            }
            jobs.step(tx, person.tenantId(), orderId, itemId, now.status(), next == null ? now.status() : next, note,
                    person.membershipId());
            return next == null ? null : now.withStatus(next);
        });
    }

    /** For anybody but the goldsmith who has it now, the item does not exist. */
    public void requireHis(JdbcClient tx, Principal person, UUID itemId) {
        if (person.role() == Role.GOLDSMITH && !work.isWith(tx, itemId, person.membershipId())) {
            throw ApiException.notFound();
        }
    }

    // -------------------------------------------- Final weights and reprice

    /** The price of the finished ornament at the locked rate. Doing it again corrects it. */
    public void complete(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.ALSO_DELIVERED, (open, now) -> {
            if (!Steps.item(now.status(), READY, person.role())) {
                throw stepNotAllowed();
            }
            if (!f.given("grossWeight")) {
                f.invalid("grossWeight");
            }
            String huid = ItemReader.huid(f, now);
            Price was = open.price(now);
            Price next = nextPrice(tx, person, open, now, f);
            Item done = now.withDetails(now.description(), now.designNotes(), now.promisedOn(), huid)
                    .withOwnersDiscount(owners(person, open, now, next.input()));
            if (now.ready() && next.same(was)) {
                return done.equals(now) ? null : done;
            }
            Price saved = calculations.save(tx, person.tenantId(), orderId, "FINAL", next, person.membershipId());
            open.prices.put(saved.id(), saved);
            if (!now.ready()) {
                jobs.step(tx, person.tenantId(), orderId, itemId, now.status(), READY, null, person.membershipId());
            }
            auditCharges(tx, person, itemId, Charges.of(was.input()), next.input(), next.changeReason());
            audit.record(tx, person.tenantId(), person.membershipId(), "ITEM_COMPLETED", "order_item", itemId, weighed(was),
                    weighed(next), next.changeReason());
            return done.withFinal(saved.id()).withStatus(READY);
        });
    }

    private static Map<String, Object> weighed(Price p) {
        return Map.of("grossWeight", p.input().gross(), "total", p.result().total());
    }

    /** The owner changes the locked rate. The day it was first locked, and the rate of that day, stay on record. */
    public void reprice(JdbcClient tx, Principal person, UUID orderId, UUID itemId, Fields f) {
        changeItem(tx, person, orderId, itemId, f, When.BOOKED_ONLY, (open, now) -> {
            BigDecimal rate = f.decimal("newRate", null, 12, 2, Need.REQUIRED);
            if (rate != null && rate.signum() == 0) {
                f.invalid("newRate");
            }
            Boolean confirmed = f.flag("confirmBigChange", false);
            String reason = neededReason(f);
            if (rate.compareTo(now.lockedRate()) == 0) {
                return null;
            }
            if (!confirmed && Rates.unusual(now.lockedRate(), rate)) {
                throw new ApiException(422, "RATE_UNUSUAL", Map.of("lastRate", now.lockedRate()));
            }
            TaxRates gst = tax.jewellery(tx, days.today(tx, person.tenantId()));
            Price estimate = calculations.price(open.prices.get(now.estimateId()).input(), now.lockedRateId(), rate, gst, reason);
            Item next = withEstimate(tx, person, open, now, estimate, reason).locked(rate, now.lockedRateId(), now.lockedAt());
            if (now.ready()) {
                Price last = calculations.save(tx, person.tenantId(), orderId, "FINAL",
                        calculations.price(open.price(now).input(), now.lockedRateId(), rate, gst, reason), person.membershipId());
                open.prices.put(last.id(), last);
                next = next.withFinal(last.id());
            }
            audit.record(tx, person.tenantId(), person.membershipId(), "REPRICED", "order_item", itemId,
                    Map.of("lockedRate", now.lockedRate()), Map.of("lockedRate", rate), reason);
            return next;
        });
    }

    // --------------------------------------------------------------- Shared

    /** A locked order with its items and the price of each that counts now. */
    private final class Open {

        private final Job job;
        private final List<Item> items;
        private final Map<UUID, Price> prices;

        private Open(Job job, List<Item> items, Map<UUID, Price> prices) {
            this.job = job;
            this.items = items;
            this.prices = prices;
        }

        private List<Item> active() {
            return items.stream().filter(i -> !i.cancelled()).toList();
        }

        private Item item(UUID id) {
            return items.stream().filter(i -> i.id().equals(id) && !i.removed()).findFirst().orElseThrow(ApiException::notFound);
        }

        private Price price(Item i) {
            return prices.get(i.priceId());
        }

        private Discount discount(Item i) {
            return new Discount(price(i).result().discount(), i.ownersDiscount());
        }

        private List<Discount> discounts() {
            return active().stream().map(this::discount).toList();
        }
    }

    private Open open(JdbcClient tx, UUID orderId) {
        Job job = jobs.lock(tx, TYPE, orderId);
        List<Item> items = new ArrayList<>(store.ofJob(tx, orderId));
        return new Open(job, items, calculations.find(tx, items.stream()
                .flatMap(i -> Stream.of(i.estimateId(), i.finalId())).filter(Objects::nonNull).toList()));
    }

    private static void requireVersion(int sent, int now) {
        if (sent != now) {
            throw ApiException.versionChanged();
        }
    }

    private static void requireStatus(Job job, String... allowed) {
        if (!List.of(allowed).contains(job.status())) {
            throw stepNotAllowed();
        }
    }

    private static ApiException stepNotAllowed() {
        return new ApiException(409, "STEP_NOT_ALLOWED");
    }

    private List<Price> atTodaysRates(JdbcClient tx, Principal person, List<ItemRequest> wanted) {
        TaxRates gst = tax.jewellery(tx, days.today(tx, person.tenantId()));
        Map<UUID, TodayRate> today = rates.todayFor(tx, person.tenantId(), wanted.stream().map(ItemRequest::caratId).toList());
        return wanted.stream().map(w -> {
            TodayRate rate = today.get(w.caratId());
            return calculations.price(w.price(), rate.id(), rate.rate(), gst, w.reason());
        }).toList();
    }

    /** {@code open} is null for a new draft. */
    private void checkRules(JdbcClient tx, Principal person, Open open, List<ItemRequest> wanted, List<Price> prices) {
        boolean typed = false;
        List<Discount> after = new ArrayList<>();
        for (int i = 0; i < wanted.size(); i++) {
            ItemRequest w = wanted.get(i);
            Item now = w.id() == null ? null : open.item(w.id());
            rules.checkCharges(tx, person.role(), w.usual(), w.price(), w.reason());
            typed |= discountTyped(w.price(), now == null ? null : open.price(now).input());
            after.add(new Discount(prices.get(i).result().discount(), owners(person, open, now, w.price())));
        }
        rules.checkDiscount(tx, person.role(), open == null ? List.of() : open.discounts(), after, typed);
    }

    /** {@code now} is null for a new item. */
    private static boolean owners(Principal person, Open open, Item now, PriceInput next) {
        return ChargeRules.owners(person.role(), now == null ? null : open.price(now).input(),
                now != null && now.ownersDiscount(), next);
    }

    /** Whether this call sets another discount than the item has now. {@code now} is null for a new item. */
    private static boolean discountTyped(PriceInput next, PriceInput now) {
        return !Objects.equals(next.discountType(), now == null ? null : now.discountType())
                || now != null && next.discountValue().compareTo(now.discountValue()) != 0;
    }

    /** {@code rate} is null while the order is a draft. */
    private Item add(JdbcClient tx, Principal person, UUID jobId, int lineNo, ItemRequest w, Price price, TodayRate rate) {
        Price saved = calculations.save(tx, person.tenantId(), jobId, "ESTIMATE", price, person.membershipId());
        Item item = Item.fresh(jobId, lineNo, w, saved.id(), owners(person, null, null, w.price()));
        UUID id = store.add(tx, person.tenantId(), rate == null ? item : item.locked(rate.rate(), rate.id(), clock.instant()));
        store.addVersion(tx, person.tenantId(), id, saved.id(), w.reason(), person.membershipId());
        auditCharges(tx, person, id, w.usual(), w.price(), w.reason());
        return store.find(tx, id).orElseThrow();
    }

    /** Adds a version to the item's estimates, but only when something in the price is different. */
    private Item withEstimate(JdbcClient tx, Principal person, Open open, Item item, Price next, String reason) {
        Price now = open.prices.get(item.estimateId());
        if (next.same(now)) {
            return item;
        }
        Price saved = calculations.save(tx, person.tenantId(), item.jobId(), "ESTIMATE", next, person.membershipId());
        store.addVersion(tx, person.tenantId(), item.id(), saved.id(), reason, person.membershipId());
        auditCharges(tx, person, item.id(), Charges.of(now.input()), next.input(), reason);
        open.prices.put(saved.id(), saved);
        return item.withEstimate(saved.id());
    }

    private void auditCharges(JdbcClient tx, Principal person, UUID itemId, Charges usual, PriceInput next, String reason) {
        if (!usual.equals(Charges.of(next))) {
            audit.record(tx, person.tenantId(), person.membershipId(), "CHARGES_CHANGED", "order_item", itemId, usual,
                    Charges.of(next), reason);
        }
    }

    /** Saves the item when it is different. Returns whether it was. */
    private boolean change(JdbcClient tx, Item now, Item next) {
        if (next.equals(now)) {
            return false;
        }
        if (!store.change(tx, next)) {
            throw ApiException.versionChanged();
        }
        return true;
    }
}
