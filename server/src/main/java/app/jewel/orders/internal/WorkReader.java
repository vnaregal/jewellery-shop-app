package app.jewel.orders.internal;

import app.jewel.jobs.Calculations;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Jobs.Step;
import app.jewel.jobs.Price;
import app.jewel.jobs.Work;
import app.jewel.setup.Carat;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Page;
import app.jewel.signin.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What a goldsmith sees: only the items they have now. */
@Component
public class WorkReader {

    /** The last row of the page before. {@code promisedOn} is null when it had no date. */
    record After(LocalDate promisedOn, UUID id) {
    }

    private final Jobs jobs;
    private final ItemStore items;
    private final Calculations calculations;
    private final Work work;
    private final ShopLists lists;

    WorkReader(Jobs jobs, ItemStore items, Calculations calculations, Work work, ShopLists lists) {
        this.jobs = jobs;
        this.items = items;
        this.calculations = calculations;
        this.work = work;
        this.lists = lists;
    }

    /** Earliest promised date first, those without a date last. */
    public Page<WorkView> page(JdbcClient tx, Principal person, String status, String cursor, int limit) {
        After after = Cursor.read(cursor, 2,
                p -> new After(p.get(0).isEmpty() ? null : LocalDate.parse(p.get(0)), UUID.fromString(p.get(1))));
        Page<Item> page = Page.of(items.page(tx, work.itemsOf(tx, person.membershipId()), status, after, limit + 1), limit,
                i -> Cursor.write(i.promisedOn() == null ? "" : i.promisedOn().toString(), i.id().toString()));
        return new Page<>(views(tx, page.items()), page.nextCursor());
    }

    public WorkView read(JdbcClient tx, Principal person, UUID itemId) {
        if (!work.isWith(tx, itemId, person.membershipId())) {
            throw ApiException.notFound();
        }
        return views(tx, List.of(items.find(tx, itemId).orElseThrow(ApiException::notFound))).getFirst();
    }

    private List<WorkView> views(JdbcClient tx, List<Item> shown) {
        Map<UUID, String> numbers = jobs.numbers(tx, shown.stream().map(Item::jobId).collect(Collectors.toSet()));
        Map<UUID, List<Step>> steps = jobs.itemSteps(tx, shown.stream().map(Item::id).toList());
        Map<UUID, Price> prices = calculations.find(tx, shown.stream()
                .flatMap(i -> Stream.of(i.estimateId(), i.finalId())).filter(Objects::nonNull).toList());
        Map<UUID, OrnamentType> types = lists.types(tx);
        Map<UUID, Carat> carats = lists.carats(tx);
        return shown.stream().map(i -> {
            OrnamentType type = types.get(i.categoryId());
            Price expected = prices.get(i.estimateId());
            Price actual = i.ready() ? prices.get(i.finalId()) : null;
            return new WorkView(i.id(), i.jobId(), numbers.get(i.jobId()), type.nameEn(), type.nameKn(),
                    carats.get(i.caratId()).code(), i.description(), i.designNotes(), expected.input().gross(),
                    expected.input().stoneWeight(), expected.result().netWeight(),
                    actual == null ? null : actual.input().gross(), actual == null ? null : actual.input().stoneWeight(),
                    actual == null ? null : actual.result().netWeight(), i.promisedOn(), i.status(), i.version(),
                    steps.getOrDefault(i.id(), List.of()).stream()
                            .map(s -> new WorkView.Event(s.oldStatus(), s.newStatus(), s.note(), s.at())).toList());
        }).toList();
    }
}
