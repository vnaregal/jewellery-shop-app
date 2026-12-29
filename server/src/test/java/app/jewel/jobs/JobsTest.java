package app.jewel.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.HttpTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class JobsTest extends HttpTest {

    @Autowired
    Jobs jobs;
    @Autowired
    Work work;
    @Autowired
    TenantTx tx;
    private UUID shop;
    private UUID owner;

    @BeforeEach
    void aShop() {
        shop = fx.shop();
        owner = fx.owner(shop);
    }

    private Job draft() {
        UUID customer = fx.customer(shop);
        return tx.run(shop, c -> jobs.create(c, shop, "ORDER", customer, "DRAFT", owner));
    }

    private void in(Consumer<JdbcClient> w) {
        tx.runVoid(shop, w);
    }

    @Test
    void saveRaisesTheVersion() {
        Job made = draft();
        assertThat(made.version()).isZero();
        assertThat(made.estimateTotal()).isEqualTo(new BigDecimal("0.00"));
        assertThat(made.createdAt()).isEqualTo(clock.instant());
        in(c -> {
            Job locked = jobs.lock(c, "ORDER", made.id());
            assertThat(locked).isEqualTo(made);
            Job next = jobs.save(c, locked.withStatus("BOOKED").withTotal(new BigDecimal("118862.00")));
            assertThat(next.version()).isEqualTo(1);
            assertThat(jobs.find(c, "ORDER", made.id())).contains(next);
            assertThatThrownBy(() -> jobs.save(c, locked)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.code()).isEqualTo("VERSION_CHANGED"));
        });
    }

    @Test
    void onlyOwnJobsOfTheRightType() {
        Job made = draft();
        for (UUID other : List.of(shop, fx.shop())) {
            assertThatThrownBy(() -> tx.run(other, c -> jobs.lock(c, other == shop ? "REPAIR" : "ORDER", made.id())))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(404));
        }
    }

    @Test
    void stepsInOrder() {
        Job made = draft();
        in(c -> {
            jobs.step(c, shop, made.id(), null, null, "DRAFT", null, owner);
            jobs.step(c, shop, made.id(), null, "DRAFT", "BOOKED", "Note", owner);
            assertThat(jobs.steps(c, made.id())).extracting(Jobs.Step::newStatus).containsExactly("DRAFT", "BOOKED");
            assertThat(jobs.steps(c, made.id()).get(1).note()).isEqualTo("Note");
        });
    }

    private UUID item(UUID job, int line) {
        return db.sql("insert into order_item (tenant_id, job_id, line_no, category_id, carat_id, description) "
                + "select :t, :j, :n, (select id from category where tenant_id = :t), "
                + "(select id from carat where tenant_id = :t limit 1), 'Chain' returning id")
                .param("t", shop).param("j", job).param("n", line).query(UUID.class).single();
    }

    @Test
    void workMovesInOneMoment() {
        UUID job = draft().id();
        UUID item = item(job, 1);
        UUID ravi = fx.member(shop, "GOLDSMITH");
        UUID kiran = fx.member(shop, "GOLDSMITH");
        in(c -> work.give(c, shop, job, item, ravi, owner));
        in(c -> assertThat(work.isWith(c, item, ravi)).isTrue());
        clock.advance(Duration.ofMinutes(5));
        in(c -> {
            work.give(c, shop, job, item, kiran, owner);
            assertThat(work.isWith(c, item, ravi)).isFalse();
            assertThat(work.goldsmiths(c, List.of(item))).isEqualTo(Map.of(item, kiran));
            assertThat(work.itemsOf(c, kiran)).containsExactly(item);
            assertThat(work.itemsOf(c, ravi)).isEmpty();
        });
        assertThat(db.sql("select coalesce(ended_at, assigned_at) from assignment where order_item_id = :i").param("i", item)
                .query(java.time.OffsetDateTime.class).list()).extracting(java.time.OffsetDateTime::toInstant)
                .containsOnly(clock.instant());
        in(c -> work.give(c, shop, job, item, null, owner));
        in(c -> assertThat(work.goldsmiths(c, List.of(item))).isEmpty());
    }

    @Test
    void allWorkOfAJobEnds() {
        UUID job = draft().id();
        UUID ravi = fx.member(shop, "GOLDSMITH");
        List<UUID> items = List.of(item(job, 1), item(job, 2));
        in(c -> items.forEach(i -> work.give(c, shop, job, i, ravi, owner)));
        in(c -> work.endAll(c, job));
        in(c -> assertThat(work.itemsOf(c, ravi)).isEmpty());
    }

    @Test
    void lockedByItsIdAlone() {
        UUID sale = fx.job(shop, fx.customer(shop), "SALE");
        in(c -> {
            Job job = jobs.lock(c, sale);
            assertThat(job.type()).isEqualTo("SALE");
            assertThat(job.retained()).isEqualTo(new BigDecimal("0.00"));
            assertThat(jobs.save(c, job.withRetained(new BigDecimal("50.00")))).isEqualTo(jobs.lock(c, sale));
        });
        assertThatThrownBy(() -> tx.runVoid(fx.shop(), c -> jobs.lock(c, sale)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void jobsOfACustomer() {
        UUID asha = fx.customer(shop);
        UUID one = fx.job(shop, asha, "ORDER");
        UUID two = fx.job(shop, asha, "SALE");
        UUID other = fx.job(shop, fx.customer(shop), "ORDER");
        in(c -> {
            assertThat(jobs.ofCustomer(c, asha)).containsExactlyInAnyOrder(one, two);
            assertThat(jobs.customers(c, List.of(one, two))).isEqualTo(Map.of(one, asha, two, asha));
            assertThat(jobs.find(c, other)).get().extracting(Job::id).isEqualTo(other);
        });
    }

    @Test
    void movedToAnotherCustomer() {
        UUID asha = fx.customer(shop);
        UUID other = fx.customer(shop);
        UUID one = fx.job(shop, asha, "ORDER");
        UUID two = fx.job(shop, other, "SALE");
        UUID three = fx.job(shop, asha, "ORDER");
        List<UUID> inOrder = java.util.stream.Stream.of(one, two, three)
                .sorted(java.util.Comparator.comparing(UUID::toString)).toList();
        in(c -> {
            assertThat(jobs.lockOf(c, List.of(asha, other))).extracting(Job::id).containsExactlyElementsOf(inOrder);
            jobs.moveTo(c, List.of(jobs.lock(c, one), jobs.lock(c, three)), other);
            assertThat(jobs.lockOf(c, List.of(other))).extracting(Job::id, Job::customerId, Job::version).containsExactlyInAnyOrder(
                    org.assertj.core.groups.Tuple.tuple(one, other, 1), org.assertj.core.groups.Tuple.tuple(two, other, 0),
                    org.assertj.core.groups.Tuple.tuple(three, other, 1));
            assertThat(jobs.lockOf(c, List.of(asha))).isEmpty();
        });
    }

    @Test
    void balancesOfSeveral() {
        UUID one = fx.job(shop, fx.customer(shop), "ORDER");
        UUID two = fx.job(shop, fx.customer(shop), "ORDER");
        fx.payment(shop, one, "RECEIPT", new BigDecimal("20000.00"));
        fx.invoice(shop, two, "SLJ/26-27/0001", new BigDecimal("500.00"));
        in(c -> assertThat(jobs.balances(c, List.of(one, two)))
                .isEqualTo(Map.of(one, jobs.balance(c, one), two, jobs.balance(c, two))));
    }

    @Test
    void handedOverOnce() {
        UUID job = fx.job(shop, fx.customer(shop), "ORDER");
        in(c -> assertThat(jobs.delivery(c, job)).isEmpty());
        in(c -> jobs.deliver(c, shop, job, "Asha", new BigDecimal("55534.00"), owner, owner));
        in(c -> assertThat(jobs.delivery(c, job)).contains(
                new Delivery("Asha", new BigDecimal("55534.00"), owner, owner, clock.instant())));
        assertThatThrownBy(() -> tx.runVoid(shop, c -> jobs.deliver(c, shop, job, "Asha", BigDecimal.ZERO, null, owner)))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    @Test
    void balanceOfABill() {
        UUID job = fx.job(shop, fx.customer(shop), "ORDER");
        fx.invoice(shop, job, "SLJ/26-27/0001", new BigDecimal("500.00"));
        in(c -> assertThat(jobs.balance(c, job).estimated()).isFalse());
    }

    /** From the database's own view, which is the only place that works it out. */
    @Test
    void balance() {
        UUID job = fx.job(shop, fx.customer(shop), "ORDER");
        db.sql("update job set estimate_total = 118862 where id = :j").param("j", job).update();
        fx.payment(shop, job, "RECEIPT", new BigDecimal("20000.00"));
        in(c -> assertThat(jobs.balance(c, job)).isEqualTo(new Jobs.Balance(true, new BigDecimal("118862.00"),
                new BigDecimal("20000.00"), new BigDecimal("98862.00"))));
    }
}
