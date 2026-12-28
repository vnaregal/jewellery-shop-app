package app.jewel.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.platform.internal.ShopStore;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import app.jewel.testsupport.HttpTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class StartWorkTest extends HttpTest {

    @Autowired
    TenantTx tenantTx;
    @Autowired
    ShopStore store;

    private void planUntil(UUID shop, String day) {
        UUID plan = UUID.randomUUID();
        db.sql("insert into plan (id, name, monthly_price) values (:id, :n, 1)").param("id", plan).param("n", "P " + plan).update();
        db.sql("""
                insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by)
                values (:t, :p, date '2020-01-01', cast(:end as date), :p)
                """).param("t", shop).param("p", plan).param("end", day).update();
    }

    private void start(UUID shop, String now) {
        StartWork at = new StartWork(store, new ShopDay(Clock.fixed(Instant.parse(now), ZoneOffset.UTC)));
        tenantTx.runVoid(shop, tx -> at.requireCanStartWork(tx, shop));
    }

    private void expired(UUID shop, String now) {
        assertThatThrownBy(() -> start(shop, now)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(403);
            assertThat(e.code()).isEqualTo("PLAN_EXPIRED");
        });
    }

    @Test
    void theLastDayIsAllowed() {
        UUID shop = fx.shop();
        planUntil(shop, "2027-01-20");
        start(shop, "2027-01-19T12:00:00Z");
        start(shop, "2027-01-20T18:29:59Z"); // 23:59 in India
        expired(shop, "2027-01-20T18:30:00Z");
        expired(fx.shop(), "2027-01-20T12:00:00Z"); // never had a plan
    }

    /** An expired shop can still do everything except start new work (AC-15). */
    @Test
    void otherCallsStillWork() {
        Shop shop = newShop();
        planUntil(shop.id(), "2020-12-31");
        String owner = shop.owner();
        assertThat(me(owner).json().path("planEndsOn").asString("")).isEqualTo("2020-12-31");
        assertThat(call("PATCH", "/api/v1/settings", owner, body(0, "dueDays", 2)).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/settings/carats", owner, null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/settings/categories", owner, null).status()).isEqualTo(200);
        assertThat(call("GET", "/api/v1/settings/tax-rules", owner, null).status()).isEqualTo(200);
        assertThat(save("/api/v1/customers", owner, UUID.randomUUID(), fields("name", "Kavitha")).status()).isEqualTo(201);
        UUID carat = db.sql("select id from carat where tenant_id = :t and code = '22K'").param("t", shop.id())
                .query(UUID.class).single();
        assertThat(call("POST", "/api/v1/rates", owner, fields("caratId", carat, "rate", "10000")).status()).isEqualTo(201);
        assertThat(call("POST", "/api/v1/users", owner,
                fields("name", "Suma", "mobile", newMobile(), "role", "STAFF")).status()).isEqualTo(201);
    }
}
