package app.jewel.shared.config;

import app.jewel.shared.tenant.PlainTx;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Stops the server when its database login could get round shop separation: PostgreSQL does not apply row
 * level security to a table's owner, a superuser or a role with BYPASSRLS.
 */
@Component
class DatabaseLoginCheck implements SmartInitializingSingleton {

    private final PlainTx tx;

    DatabaseLoginCheck(PlainTx tx) {
        this.tx = tx;
    }

    @Override
    public void afterSingletonsInstantiated() {
        boolean unsafe = tx.run(c -> c.sql("""
                select r.rolsuper or r.rolbypassrls or exists (
                    select 1 from pg_tables t
                    where t.schemaname = 'public' and pg_has_role(current_user, t.tableowner::name, 'MEMBER'))
                from pg_roles r where r.rolname = current_user
                """).query(Boolean.class).single());
        if (unsafe) {
            throw new IllegalStateException("The server's database login must not own tables, be a superuser or "
                    + "bypass row level security. Use jewel_app for the server and jewel_owner only for Flyway.");
        }
    }
}
