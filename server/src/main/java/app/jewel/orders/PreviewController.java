package app.jewel.orders;

import app.jewel.jobs.Calculations;
import app.jewel.jobs.Price;
import app.jewel.orders.internal.ChargeRules;
import app.jewel.orders.internal.ItemReader;
import app.jewel.orders.internal.ItemRequest;
import app.jewel.orders.internal.PriceView;
import app.jewel.orders.internal.ShopLists;
import app.jewel.pricing.InvoiceTotals;
import app.jewel.pricing.Pricing;
import app.jewel.pricing.TaxRates;
import app.jewel.rates.Rates;
import app.jewel.rates.TodayRate;
import app.jewel.setup.ItemTax;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.input.Fields;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Prices at today's rates, before anything is saved. */
@RestController
@RequestMapping("/api/v1/calculations")
class PreviewController {

    private final TenantTx tenantTx;
    private final ShopLists lists;
    private final Rates rates;
    private final ItemTax tax;
    private final ShopDay days;
    private final Calculations calculations;
    private final ChargeRules rules;

    PreviewController(TenantTx tenantTx, ShopLists lists, Rates rates, ItemTax tax, ShopDay days,
            Calculations calculations, ChargeRules rules) {
        this.tenantTx = tenantTx;
        this.lists = lists;
        this.rates = rates;
        this.tax = tax;
        this.days = days;
        this.calculations = calculations;
        this.rules = rules;
    }

    record Preview(List<PriceView> items, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal roundOff,
            BigDecimal total) {
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping("/preview")
    Preview preview(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> preview(tx, f, person));
    }

    private Preview preview(JdbcClient tx, Fields f, Principal person) {
        ItemReader reader = lists.reader(tx);
        List<ItemRequest> items = f.list("items", 1, ShopLists.MOST_ITEMS).stream().map(reader::forPrice).toList();
        f.check();
        TaxRates gst = tax.jewellery(tx, days.today(tx, person.tenantId()));
        Map<UUID, TodayRate> today = rates.todayFor(tx, person.tenantId(), items.stream().map(ItemRequest::caratId).toList());
        List<Price> prices = new ArrayList<>();
        for (ItemRequest i : items) {
            rules.checkCharges(tx, person.role(), i.usual(), i.price(), i.reason());
            TodayRate rate = today.get(i.caratId());
            prices.add(calculations.price(i.price(), rate.id(), rate.rate(), gst, i.reason()));
        }
        rules.checkDiscount(tx, person.role(), BigDecimal.ZERO, ShopLists.discount(prices), true);
        BigDecimal total = calculations.total(prices);
        InvoiceTotals sums = Pricing.invoiceTotals(prices.stream().map(Price::result).toList());
        return new Preview(prices.stream().map(PriceView::of).toList(), sums.taxable(), sums.cgst(), sums.sgst(),
                sums.roundOff(), total);
    }
}
