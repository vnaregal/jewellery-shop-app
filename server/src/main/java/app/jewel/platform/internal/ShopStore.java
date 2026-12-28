package app.jewel.platform.internal;

import app.jewel.shared.input.Text;
import app.jewel.shared.time.DbTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class ShopStore {

    public enum Status { ACTIVE, BLOCKED }

    /** What the administrator sees of a shop. The plan fields are null for a shop without a plan. */
    public record ShopRow(UUID id, String name, Status status, UUID planId, String planName, LocalDate planEndsOn,
            int version) {
    }

    /** The place of a shop in the list. */
    public record After(String name, UUID id) {
    }

    /** Plan rows cannot be changed, so the one recorded last counts: a mistake is corrected by recording another. */
    private static final String SHOPS = """
            select t.id, t.name, t.status, t.version, s.plan_id, p.name as plan_name, s.ends_on
            from tenant t
            left join lateral (select plan_id, ends_on from subscription where tenant_id = t.id
                               order by recorded_at desc, id desc limit 1) s on true
            left join plan p on p.id = s.plan_id
            """;

    private final Clock clock;

    ShopStore(Clock clock) {
        this.clock = clock;
    }

    public Optional<ShopRow> find(JdbcClient tx, UUID id) {
        return tx.sql(SHOPS + " where t.id = :id").param("id", id).query(ShopStore::row).optional();
    }

    /** {@code status}, {@code text} and {@code after} may be null. */
    public List<ShopRow> list(JdbcClient tx, Status status, String text, After after, int count) {
        return tx.sql(SHOPS + """
                 where (cast(:status as text) is null or t.status = :status)
                   and (cast(:text as text) is null or t.name ilike :text escape '\\')
                   and (cast(:name as text) is null or (t.name, t.id) > (cast(:name as text), cast(:after as uuid)))
                 order by t.name, t.id limit :count
                """).param("status", status == null ? null : status.name())
                .param("text", text == null ? null : Text.anywhere(text)).param("name", after == null ? null : after.name())
                .param("after", after == null ? null : after.id()).param("count", count).query(ShopStore::row).list();
    }

    /** False when there is a shop with this ID. Waits for another request that is making it. */
    public boolean add(JdbcClient tx, UUID id, String name) {
        return tx.sql("insert into tenant (id, name, created_at) values (:id, :name, :now) on conflict (id) do nothing")
                .param("id", id).param("name", name).param("now", DbTime.of(clock.instant())).update() == 1;
    }

    /** The hash of the request that made this shop. */
    public Optional<String> requestHash(JdbcClient tx, UUID id) {
        return tx.sql("""
                select new_value ->> 'requestHash' from platform_audit
                where tenant_id = :id and action = 'SHOP_CREATED'
                """).param("id", id).query(String.class).optional();
    }

    /** Raises the version, and sets the status when one is given. False when someone else was faster. */
    public boolean change(JdbcClient tx, UUID id, int version, Status status) {
        return tx.sql("""
                update tenant set status = coalesce(cast(:status as text), status), version = version + 1
                where id = :id and version = :version
                """).param("status", status == null ? null : status.name()).param("id", id)
                .param("version", version).update() == 1;
    }

    public void addPlan(JdbcClient tx, UUID tenantId, UUID planId, LocalDate startsOn, LocalDate endsOn, UUID by) {
        tx.sql("""
                insert into subscription (tenant_id, plan_id, starts_on, ends_on, recorded_by, recorded_at)
                values (:t, :p, :from, :to, :by, :now)
                """).param("t", tenantId).param("p", planId).param("from", startsOn).param("to", endsOn)
                .param("by", by).param("now", DbTime.of(clock.instant())).update();
    }

    private static ShopRow row(ResultSet r, int n) throws SQLException {
        return new ShopRow(r.getObject("id", UUID.class), r.getString("name"), Status.valueOf(r.getString("status")),
                r.getObject("plan_id", UUID.class), r.getString("plan_name"), r.getObject("ends_on", LocalDate.class),
                r.getInt("version"));
    }
}
