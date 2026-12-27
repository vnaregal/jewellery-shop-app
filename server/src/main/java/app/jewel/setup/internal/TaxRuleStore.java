package app.jewel.setup.internal;

import app.jewel.setup.TaxRules.Component;
import app.jewel.setup.TaxRules.Part;
import app.jewel.setup.TaxRules.WorkType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TaxRuleStore {

    public record Rule(UUID id, Part part, BigDecimal gstRate, LocalDate effectiveFrom) {
    }

    /** Latest start first. For the same date, the one added last comes first: IDs sort by time. */
    public List<Rule> newestFirst(JdbcClient tx) {
        return tx.sql("select * from tax_rule order by effective_from desc, id desc")
                .query((r, n) -> new Rule(r.getObject("id", UUID.class),
                        Part.of(WorkType.valueOf(r.getString("work_type")), Component.valueOf(r.getString("component"))),
                        r.getBigDecimal("gst_rate"), r.getObject("effective_from", LocalDate.class))).list();
    }

    public UUID add(JdbcClient tx, UUID tenantId, Part part, BigDecimal rate, LocalDate from) {
        return tx.sql("""
                insert into tax_rule (tenant_id, work_type, component, gst_rate, effective_from)
                values (:t, :work, :component, :rate, :from) returning id
                """).param("t", tenantId).param("work", part.workType().name())
                .param("component", part.component().name()).param("rate", rate).param("from", from)
                .query(UUID.class).single();
    }
}
