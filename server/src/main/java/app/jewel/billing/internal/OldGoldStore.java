package app.jewel.billing.internal;

import app.jewel.billing.internal.PaymentStore.After;
import app.jewel.shared.time.DbTime;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class OldGoldStore {

    /** {@code rate} is {@code dayRate}, unless the owner changed it, and then there is a reason. */
    record Details(String description, UUID caratId, BigDecimal grossWeight, BigDecimal deductionWeight, BigDecimal netWeight,
            BigDecimal lossPercent, BigDecimal payableWeight, UUID dailyRateId, BigDecimal dayRate, BigDecimal rate,
            String rateReason, UUID rateChangedBy, BigDecimal value) {
        @Override
        public String toString() {
            return "Details[" + caratId + "]";
        }
    }

    /** Old gold with the payment it is. */
    public record Row(Payment payment, Details gold) {
    }

    /** Each of these may be null. */
    public record Filter(LocalDate from, LocalDate to, UUID caratId) {
    }

    void add(JdbcClient tx, UUID tenantId, UUID paymentId, Details d) {
        tx.sql("""
                insert into old_gold (tenant_id, payment_id, description, carat_id, gross_weight, deduction_weight, net_weight,
                    loss_percent, payable_weight, daily_rate_id, day_rate, rate, rate_reason, rate_changed_by, value)
                values (:t, :payment, :description, :carat, :gross, :deduction, :net,
                    :loss, :payable, :dayRateId, :dayRate, :rate, :reason, :changedBy, :value)
                """).param("t", tenantId).param("payment", paymentId).param("description", d.description())
                .param("carat", d.caratId()).param("gross", d.grossWeight()).param("deduction", d.deductionWeight())
                .param("net", d.netWeight()).param("loss", d.lossPercent()).param("payable", d.payableWeight())
                .param("dayRateId", d.dailyRateId()).param("dayRate", d.dayRate()).param("rate", d.rate())
                .param("reason", d.rateReason()).param("changedBy", d.rateChangedBy()).param("value", d.value()).update();
    }

    /** Newest first. {@code after} is null for the first page. */
    public List<Row> newest(JdbcClient tx, Filter f, After after, int count) {
        return tx.sql(PaymentStore.READ + """
                join old_gold g on g.payment_id = p.id
                where p.kind = 'RECEIPT'
                  and (cast(:from as date) is null or p.business_date >= :from)
                  and (cast(:to as date) is null or p.business_date <= :to)
                  and (cast(:carat as uuid) is null or g.carat_id = :carat)
                  and (cast(:id as uuid) is null or (p.at, p.id) < (cast(:at as timestamptz), cast(:id as uuid)))
                order by p.at desc, p.id desc limit :count
                """).param("from", f.from()).param("to", f.to()).param("carat", f.caratId())
                .param("id", after == null ? null : after.id()).param("at", after == null ? null : DbTime.of(after.at()))
                .param("count", count).query((r, n) -> new Row(PaymentStore.row(r, n), details(r))).list();
    }

    private static Details details(ResultSet r) throws SQLException {
        return new Details(r.getString("description"), r.getObject("carat_id", UUID.class), r.getBigDecimal("gross_weight"),
                r.getBigDecimal("deduction_weight"), r.getBigDecimal("net_weight"), r.getBigDecimal("loss_percent"),
                r.getBigDecimal("payable_weight"), r.getObject("daily_rate_id", UUID.class), r.getBigDecimal("day_rate"),
                r.getBigDecimal("rate"), r.getString("rate_reason"), r.getObject("rate_changed_by", UUID.class),
                r.getBigDecimal("value"));
    }
}
