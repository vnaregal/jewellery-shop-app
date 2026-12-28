package app.jewel.rates.internal;

import app.jewel.shared.time.DbTime;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class RateStore {

    /** {@code enteredBy} is the member. */
    public record Entry(UUID id, UUID caratId, LocalDate businessDate, BigDecimal rate, Instant enteredAt,
            UUID enteredBy) {
    }

    /** The place of an entry in the history. */
    public record After(Instant enteredAt, UUID id) {
    }

    private static final String LATEST = " order by entered_at desc, id desc limit 1";

    private final Clock clock;

    RateStore(Clock clock) {
        this.clock = clock;
    }

    public UUID add(JdbcClient tx, UUID tenantId, UUID caratId, LocalDate day, BigDecimal rate, UUID by) {
        return tx.sql("""
                insert into daily_rate (tenant_id, carat_id, business_date, rate, entered_by, entered_at)
                values (:t, :c, :day, :rate, :by, :now) returning id
                """).param("t", tenantId).param("c", caratId).param("day", day).param("rate", rate).param("by", by)
                .param("now", DbTime.of(clock.instant())).query(UUID.class).single();
    }

    public Entry find(JdbcClient tx, UUID id) {
        return tx.sql("select * from daily_rate where id = :id").param("id", id).query(RateStore::row).single();
    }

    public Optional<Entry> onDay(JdbcClient tx, UUID caratId, LocalDate day) {
        return tx.sql("select * from daily_rate where carat_id = :c and business_date = :day" + LATEST)
                .param("c", caratId).param("day", day).query(RateStore::row).optional();
    }

    /** The last entry on any day, only to compare a new one with. */
    public Optional<Entry> last(JdbcClient tx, UUID caratId) {
        return tx.sql("select * from daily_rate where carat_id = :c" + LATEST).param("c", caratId)
                .query(RateStore::row).optional();
    }

    /** Newest first. Every filter may be null; both dates are included. */
    public List<Entry> history(JdbcClient tx, UUID caratId, LocalDate from, LocalDate to, After after, int count) {
        return tx.sql("""
                select * from daily_rate
                where (cast(:c as uuid) is null or carat_id = cast(:c as uuid))
                  and (cast(:from as date) is null or business_date >= cast(:from as date))
                  and (cast(:to as date) is null or business_date <= cast(:to as date))
                  and (cast(:id as uuid) is null
                       or (entered_at, id) < (cast(:at as timestamptz), cast(:id as uuid)))
                order by entered_at desc, id desc limit :count
                """).param("c", caratId).param("from", from).param("to", to)
                .param("at", after == null ? null : DbTime.of(after.enteredAt()))
                .param("id", after == null ? null : after.id()).param("count", count).query(RateStore::row).list();
    }

    private static Entry row(ResultSet r, int n) throws SQLException {
        return new Entry(r.getObject("id", UUID.class), r.getObject("carat_id", UUID.class),
                r.getObject("business_date", LocalDate.class), r.getBigDecimal("rate"), DbTime.read(r, "entered_at"),
                r.getObject("entered_by", UUID.class));
    }
}
