package app.jewel.platform.internal;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class PlanStore {

    public record Plan(UUID id, String name, BigDecimal monthlyPrice, boolean active, int version) {
    }

    public List<Plan> all(JdbcClient tx) {
        return tx.sql("select * from plan order by name, id").query(PlanStore::row).list();
    }

    public Optional<Plan> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from plan where id = :id").param("id", id).query(PlanStore::row).optional();
    }

    public UUID add(JdbcClient tx, Plan p) {
        return tx.sql("insert into plan (name, monthly_price, active) values (:name, :price, :active) returning id")
                .param("name", p.name()).param("price", p.monthlyPrice()).param("active", p.active())
                .query(UUID.class).single();
    }

    public boolean change(JdbcClient tx, Plan p) {
        return tx.sql("""
                update plan set name = :name, monthly_price = :price, active = :active, version = version + 1
                where id = :id and version = :version
                """).param("name", p.name()).param("price", p.monthlyPrice()).param("active", p.active())
                .param("id", p.id()).param("version", p.version()).update() == 1;
    }

    private static Plan row(ResultSet r, int n) throws SQLException {
        return new Plan(r.getObject("id", UUID.class), r.getString("name"), r.getBigDecimal("monthly_price"),
                r.getBoolean("active"), r.getInt("version"));
    }
}
