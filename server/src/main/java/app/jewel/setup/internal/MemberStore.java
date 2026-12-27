package app.jewel.setup.internal;

import app.jewel.shared.access.Role;
import app.jewel.shared.time.DbTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class MemberStore {

    /** {@code userId} is the person behind the mobile number. */
    public record Member(UUID id, UUID userId, String name, Role role, boolean active, int version) {
    }

    private final Clock clock;

    MemberStore(Clock clock) {
        this.clock = clock;
    }

    public List<Member> all(JdbcClient tx) {
        return tx.sql("select * from membership order by lower(name), id").query(MemberStore::row).list();
    }

    public Optional<Member> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from membership where id = :id").param("id", id).query(MemberStore::row).optional();
    }

    public Optional<Member> ofPerson(JdbcClient tx, UUID userId) {
        return tx.sql("select * from membership where app_user_id = :u").param("u", userId)
                .query(MemberStore::row).optional();
    }

    /** Always locked in the same order, so two owners who remove each other cannot both see the other as active. */
    public List<Member> lockActiveOwners(JdbcClient tx) {
        return tx.sql("select * from membership where role = 'OWNER' and active order by id for update")
                .query(MemberStore::row).list();
    }

    public UUID add(JdbcClient tx, UUID tenantId, UUID userId, String name, Role role) {
        return tx.sql("""
                insert into membership (tenant_id, app_user_id, name, role, created_at)
                values (:t, :u, :name, :role, :now) returning id
                """).param("t", tenantId).param("u", userId).param("name", name).param("role", role.name())
                .param("now", DbTime.of(clock.instant())).query(UUID.class).single();
    }

    public boolean change(JdbcClient tx, Member m) {
        return tx.sql("""
                update membership set app_user_id = :u, name = :name, role = :role, active = :active,
                    version = version + 1
                where id = :id and version = :version
                """).param("u", m.userId()).param("name", m.name()).param("role", m.role().name())
                .param("active", m.active()).param("id", m.id()).param("version", m.version()).update() == 1;
    }

    public boolean signOut(JdbcClient tx, UUID id) {
        return tx.sql("update membership set signed_out_at = :now where id = :id")
                .param("now", DbTime.of(clock.instant())).param("id", id).update() == 1;
    }

    private static Member row(ResultSet r, int n) throws SQLException {
        return new Member(r.getObject("id", UUID.class), r.getObject("app_user_id", UUID.class), r.getString("name"),
                Role.valueOf(r.getString("role")), r.getBoolean("active"), r.getInt("version"));
    }
}
