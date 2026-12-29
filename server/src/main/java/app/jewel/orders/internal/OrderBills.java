package app.jewel.orders.internal;

import app.jewel.billing.BillItem;
import app.jewel.billing.BillSource;
import app.jewel.jobs.Calculations;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Price;
import app.jewel.pricing.TaxRates;
import app.jewel.setup.Carat;
import app.jewel.setup.ItemTax;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import app.jewel.shared.error.ApiException;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The finished ornaments of an order, for its bill (LLD 7.4). */
@Component
class OrderBills implements BillSource {

    private static final Set<String> FINISHED = Set.of("READY", "DELIVERED");

    private final Jobs jobs;
    private final ItemStore store;
    private final Calculations calculations;
    private final ItemTax tax;
    private final ShopLists lists;

    OrderBills(Jobs jobs, ItemStore store, Calculations calculations, ItemTax tax, ShopLists lists) {
        this.jobs = jobs;
        this.store = store;
        this.calculations = calculations;
        this.tax = tax;
        this.lists = lists;
    }

    @Override
    public String jobType() {
        return Orders.TYPE;
    }

    /** The gold rate stays locked. Only the GST rates may be others than on the day the ornament was finished. */
    @Override
    public List<BillItem> items(JdbcClient tx, Principal person, Job job, LocalDate day) {
        List<Item> items = store.ofJob(tx, job.id()).stream().filter(i -> !i.cancelled()).toList();
        if (!FINISHED.contains(job.status()) || !items.stream().allMatch(Item::ready)) {
            throw new ApiException(409, "NOT_READY");
        }
        TaxRates gst = tax.jewellery(tx, day);
        Map<UUID, Price> saved = calculations.find(tx, items.stream().map(Item::finalId).toList());
        Map<UUID, OrnamentType> types = lists.types(tx);
        Map<UUID, Carat> carats = lists.carats(tx);
        List<BillItem> out = new ArrayList<>();
        for (Item i : items) {
            Price price = calculations.price(saved.get(i.finalId()).input(), i.lockedRateId(), i.lockedRate(), gst, null);
            if (price.same(saved.get(i.finalId()))) {
                price = saved.get(i.finalId());
            } else {
                price = calculations.save(tx, person.tenantId(), job.id(), "FINAL", price, person.membershipId());
                if (!store.change(tx, i.withFinal(price.id()))) {
                    throw ApiException.versionChanged();
                }
            }
            OrnamentType type = types.get(i.categoryId());
            Carat carat = carats.get(i.caratId());
            out.add(new BillItem(i.id(), i.lineNo(), type.nameEn(), type.nameKn(), i.description(), type.hsn(), carat.code(),
                    carat.fineness(), i.huid(), price));
        }
        BigDecimal total = calculations.total(out.stream().map(BillItem::price).toList());
        if (total.compareTo(job.estimateTotal()) != 0) {
            jobs.save(tx, job.withTotal(total));
        }
        return out;
    }
}
