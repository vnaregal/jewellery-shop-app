package app.jewel.shared.time;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.shared.tenant.TenantTx;
import app.jewel.testsupport.Fixtures;
import app.jewel.testsupport.TestDb;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ShopDayTest {

    @Test
    void theDayChangesAtMidnightInIndia() {
        TestDb db = TestDb.get();
        db.migrate();
        UUID shop = new Fixtures().tenant();
        TenantTx tx = new TenantTx(db.app());
        assertThat(day(tx, shop, "2027-01-20T18:29:59Z")).isEqualTo(LocalDate.of(2027, 1, 20));
        assertThat(day(tx, shop, "2027-01-20T18:30:00Z")).isEqualTo(LocalDate.of(2027, 1, 21));
    }

    private static LocalDate day(TenantTx tx, UUID shop, String now) {
        ShopDay days = new ShopDay(Clock.fixed(Instant.parse(now), ZoneOffset.UTC));
        return tx.run(shop, c -> days.today(c, shop));
    }
}
