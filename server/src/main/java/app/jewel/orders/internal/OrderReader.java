package app.jewel.orders.internal;

import app.jewel.jobs.PriceView;
import app.jewel.billing.Bills;
import app.jewel.billing.Bills.Active;
import app.jewel.customers.Customers;
import app.jewel.jobs.Calculations;
import app.jewel.jobs.Delivery;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Jobs.Step;
import app.jewel.jobs.Price;
import app.jewel.jobs.Work;
import app.jewel.orders.internal.ItemStore.Version;
import app.jewel.orders.internal.OrderView.Estimate;
import app.jewel.orders.internal.OrderView.Event;
import app.jewel.orders.internal.OrderView.ItemView;
import app.jewel.setup.Carat;
import app.jewel.setup.Members;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import app.jewel.shared.error.ApiException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Puts together what owner and staff see of an order. */
@Component
public class OrderReader {

    private final Jobs jobs;
    private final Bills bills;
    private final ItemStore items;
    private final Calculations calculations;
    private final Work work;
    private final Members members;
    private final Customers customers;
    private final ShopLists lists;

    OrderReader(Jobs jobs, Bills bills, ItemStore items, Calculations calculations, Work work, Members members, Customers customers,
            ShopLists lists) {
        this.jobs = jobs;
        this.bills = bills;
        this.items = items;
        this.calculations = calculations;
        this.work = work;
        this.members = members;
        this.customers = customers;
        this.lists = lists;
    }

    private static OrderView.Delivery delivery(Delivery d, Map<UUID, String> names) {
        return d == null ? null : new OrderView.Delivery(d.recipient(), d.creditAmount(),
                d.creditApprovedBy() == null ? null : names.get(d.creditApprovedBy()), names.get(d.by()), d.at());
    }

    public OrderView read(JdbcClient tx, UUID orderId) {
        Job job = jobs.find(tx, Orders.TYPE, orderId).orElseThrow(ApiException::notFound);
        List<Item> shown = items.ofJob(tx, orderId).stream().filter(i -> !i.removed()).toList();
        Set<UUID> itemIds = shown.stream().map(Item::id).collect(Collectors.toSet());
        List<Version> versions = items.versions(tx, itemIds);
        List<Step> steps = jobs.steps(tx, orderId);
        Map<UUID, UUID> goldsmiths = work.goldsmiths(tx, itemIds);
        Map<UUID, Price> prices = calculations.find(tx, Stream.concat(versions.stream().map(Version::calculationId),
                shown.stream().map(Item::finalId).filter(Objects::nonNull)).toList());
        Set<UUID> people = new HashSet<>(goldsmiths.values());
        versions.forEach(v -> people.add(v.by()));
        steps.forEach(s -> people.add(s.by()));
        Delivery handedOver = jobs.delivery(tx, orderId).orElse(null);
        if (handedOver != null) {
            people.add(handedOver.by());
            people.add(handedOver.creditApprovedBy());
        }
        Map<UUID, String> names = members.names(tx, people);
        Active bill = bills.active(tx, orderId).orElse(null);
        Map<UUID, OrnamentType> types = lists.types(tx);
        Map<UUID, Carat> carats = lists.carats(tx);

        List<ItemView> views = shown.stream().map(i -> {
            OrnamentType type = types.get(i.categoryId());
            UUID goldsmith = goldsmiths.get(i.id());
            List<Estimate> estimates = versions.stream().filter(v -> v.itemId().equals(i.id()))
                    .map(v -> new Estimate(v.versionNo(), PriceView.of(prices.get(v.calculationId())), v.reason(),
                            names.get(v.by()), v.at())).toList();
            return new ItemView(i.id(), i.lineNo(), i.categoryId(), type.nameEn(), type.nameKn(), i.caratId(),
                    carats.get(i.caratId()).code(), i.description(), i.designNotes(), i.promisedOn(), i.status(),
                    i.lockedRate(), i.lockedAt(), goldsmith, goldsmith == null ? null : names.get(goldsmith), i.huid(),
                    i.cancelReason(), i.version(), PriceView.of(prices.get(i.estimateId())),
                    i.finalId() == null ? null : PriceView.of(prices.get(i.finalId())), estimates);
        }).toList();
        return new OrderView(job.id(), job.number(), job.status(), job.version(), job.customerId(),
                customers.names(tx, List.of(job.customerId())).get(job.customerId()), job.businessDate(), job.bookedAt(),
                job.bookedAt() != null, job.statusReason(), views, jobs.balance(tx, orderId),
                job.retained(), bill == null ? null : new OrderView.Bill(bill.id(), bill.number(), bill.date(), bill.total()),
                bill == null && job.status().equals("DELIVERED"), delivery(handedOver, names),
                steps.stream().filter(s -> s.itemId() == null || itemIds.contains(s.itemId()))
                        .map(s -> new Event(s.itemId(), s.oldStatus(), s.newStatus(), s.note(), names.get(s.by()), s.at()))
                        .toList());
    }
}
