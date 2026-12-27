package app.jewel.setup.internal;

import app.jewel.setup.Carat;
import app.jewel.setup.Carat.Metal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class CaratStore {

    public List<Carat> all(JdbcClient tx) {
        return tx.sql("select * from carat order by sort_order, code, id").query(CaratStore::row).list();
    }

    public Optional<Carat> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from carat where id = :id").param("id", id).query(CaratStore::row).optional();
    }

    public int nextPlace(JdbcClient tx) {
        return tx.sql("select least(coalesce(max(sort_order), 0) + 1, 999) from carat").query(Integer.class).single();
    }

    /** Gives the ID of the new row; {@code c.id()} is not used. */
    public UUID add(JdbcClient tx, UUID tenantId, Carat c) {
        return tx.sql("""
                insert into carat (tenant_id, metal, code, fineness, sort_order, active)
                values (:t, :metal, :code, :fineness, :place, :active) returning id
                """).param("t", tenantId).param("metal", c.metal().name()).param("code", c.code())
                .param("fineness", c.fineness()).param("place", c.sortOrder()).param("active", c.active())
                .query(UUID.class).single();
    }

    public boolean change(JdbcClient tx, Carat c) {
        return tx.sql("""
                update carat set fineness = :fineness, sort_order = :place, active = :active, version = version + 1
                where id = :id and version = :version
                """).param("fineness", c.fineness()).param("place", c.sortOrder()).param("active", c.active())
                .param("id", c.id()).param("version", c.version()).update() == 1;
    }

    private static Carat row(ResultSet r, int n) throws SQLException {
        return new Carat(r.getObject("id", UUID.class), Metal.valueOf(r.getString("metal")), r.getString("code"),
                r.getBigDecimal("fineness"), r.getInt("sort_order"), r.getBoolean("active"), r.getInt("version"));
    }
}
