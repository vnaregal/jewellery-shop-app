package app.jewel.setup.internal;

import app.jewel.setup.internal.Category.WastageType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Component;

@Component
public class CategoryStore {

    public List<Category> all(JdbcClient tx) {
        return tx.sql("select * from category order by name_en, id").query(CategoryStore::row).list();
    }

    public Optional<Category> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from category where id = :id").param("id", id).query(CategoryStore::row).optional();
    }

    /** Gives the ID of the new row; {@code c.id()} is not used. */
    public UUID add(JdbcClient tx, UUID tenantId, Category c) {
        return values(tx.sql("""
                insert into category (tenant_id, name_en, name_kn, hsn, wastage_type, wastage_value, making_rate,
                                      min_making, active)
                values (:t, :en, :kn, :hsn, :type, :wastage, :making, :min, :active) returning id
                """).param("t", tenantId), c).query(UUID.class).single();
    }

    public boolean change(JdbcClient tx, Category c) {
        return values(tx.sql("""
                update category set name_en = :en, name_kn = :kn, hsn = :hsn, wastage_type = :type,
                    wastage_value = :wastage, making_rate = :making, min_making = :min, active = :active,
                    version = version + 1
                where id = :id and version = :version
                """).param("id", c.id()).param("version", c.version()), c).update() == 1;
    }

    private static StatementSpec values(StatementSpec sql, Category c) {
        return sql.param("en", c.nameEn()).param("kn", c.nameKn()).param("hsn", c.hsn())
                .param("type", c.wastageType().name()).param("wastage", c.wastageValue()).param("making", c.makingRate())
                .param("min", c.minMaking()).param("active", c.active());
    }

    private static Category row(ResultSet r, int n) throws SQLException {
        return new Category(r.getObject("id", UUID.class), r.getString("name_en"), r.getString("name_kn"),
                r.getString("hsn"), WastageType.valueOf(r.getString("wastage_type")), r.getBigDecimal("wastage_value"),
                r.getBigDecimal("making_rate"), r.getBigDecimal("min_making"), r.getBoolean("active"),
                r.getInt("version"));
    }
}
