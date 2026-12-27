package app.jewel.shared.time;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The calendar day in a shop's own time zone. Every "today" comes from here. */
@Component
public class ShopDay {

    private final Clock clock;

    public ShopDay(Clock clock) {
        this.clock = clock;
    }

    public LocalDate today(JdbcClient tx, UUID tenantId) {
        String zone = tx.sql("select timezone from tenant where id = :id").param("id", tenantId)
                .query(String.class).single();
        return LocalDate.now(clock.withZone(ZoneId.of(zone)));
    }
}
