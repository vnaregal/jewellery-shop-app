package app.jewel.signin.internal;

import app.jewel.shared.access.Role;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.tenant.UserTx;
import app.jewel.shared.time.DbTime;
import app.jewel.signin.AllowedAction.StaffRules;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads people and their shops. Other modules own the shop tables, so nothing here writes to them. */
@Component
public class PeopleReader {

    public record Person(UUID id, boolean platformAdmin) {
    }

    private final PlainTx plainTx;
    private final UserTx userTx;
    private final TenantTx tenantTx;

    PeopleReader(PlainTx plainTx, UserTx userTx, TenantTx tenantTx) {
        this.plainTx = plainTx;
        this.userTx = userTx;
        this.tenantTx = tenantTx;
    }

    public Optional<Person> findByMobile(String mobile) {
        return plainTx.run(c -> c.sql("select id, is_platform_admin from app_user where mobile = :m").param("m", mobile)
                .query((r, n) -> new Person(r.getObject("id", UUID.class), r.getBoolean("is_platform_admin"))).optional());
    }

    public boolean isPlatformAdmin(UUID userId) {
        return plainTx.run(c -> c.sql("select is_platform_admin from app_user where id = :id").param("id", userId)
                .query(Boolean.class).single());
    }

    /** Every shop of this person, also those they may not use now, by shop name. */
    public List<ShopAccess> shopsOf(UUID userId) {
        return userTx.run(userId, PeopleReader::shops);
    }

    public StaffRules staffRules(UUID tenantId) {
        return tenantTx.run(tenantId, c -> c.sql("""
                select staff_discount_limit > 0 as discount, staff_can_enter_rates, staff_can_view_reports,
                       staff_can_change_charges
                from shop_settings
                """).query((r, n) -> new StaffRules(r.getBoolean("discount"), r.getBoolean("staff_can_enter_rates"),
                r.getBoolean("staff_can_view_reports"), r.getBoolean("staff_can_change_charges")))
                .optional().orElse(StaffRules.NONE));
    }

    /** Inside a transaction with the person set: row level security then shows only their own memberships. */
    static List<ShopAccess> shops(JdbcClient c) {
        return c.sql("""
                select m.id, m.tenant_id, t.name as shop_name, m.name, m.role, m.active, t.status = 'BLOCKED' as blocked,
                       t.is_demo, m.signed_out_at,
                       (select s.ends_on from subscription s where s.tenant_id = m.tenant_id
                        order by s.recorded_at desc, s.id desc limit 1) as plan_ends_on
                from membership m
                join tenant t on t.id = m.tenant_id
                order by t.name, m.id
                """).query((r, n) -> new ShopAccess(r.getObject("id", UUID.class), r.getObject("tenant_id", UUID.class),
                r.getString("shop_name"), r.getString("name"), Role.valueOf(r.getString("role")), r.getBoolean("active"),
                r.getBoolean("blocked"), r.getBoolean("is_demo"), DbTime.read(r, "signed_out_at"),
                r.getObject("plan_ends_on", LocalDate.class))).list();
    }
}
