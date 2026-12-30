package app.jewel.billing.internal;

import app.jewel.billing.Bills.Found;
import app.jewel.shared.time.DbTime;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class PaymentStore {

    /** What is saved. {@code payerPan} and {@code approvedBy} may be null. */
    record Entry(UUID jobId, String number, String kind, String method, BigDecimal amount, int direction, String reference,
            UUID originalId, String reason, LocalDate day, String payerPan, UUID approvedBy, UUID by, Instant at) {
        @Override
        public String toString() {
            return "Entry[" + number + "]";
        }
    }

    public record After(Instant at, UUID id) {
    }

    /** Each of these may be null. */
    public record Filter(UUID jobId, LocalDate from, LocalDate to, String method) {
    }

    static final String READ = "select *, exists (select 1 from payment r where r.original_id = p.id "
            + "and r.kind = 'REVERSAL') as reversed from payment p ";

    /** Its first condition must be one that an index can answer under row level security: see V7. */
    static final String BY_NUMBER = READ + """
            where p.last_part = :last
              and (cast(:year as text) is null or split_part(p.number, '/', 2) = :year)
              and (cast(:letters as text) is null or upper(split_part(p.number, '/', 1)) = :letters)
            order by p.at desc, p.id desc limit :most
            """;

    public Payment add(JdbcClient tx, UUID tenantId, Entry e) {
        UUID id = tx.sql("""
                insert into payment (tenant_id, job_id, number, kind, method, amount, direction, reference, original_id,
                    reason, business_date, payer_pan, approved_by, by_member, at)
                values (:t, :job, :number, :kind, :method, :amount, :direction, :reference, :original,
                    :reason, :day, :pan, :approved, :by, :at) returning id
                """).param("t", tenantId).param("job", e.jobId()).param("number", e.number()).param("kind", e.kind())
                .param("method", e.method()).param("amount", e.amount()).param("direction", e.direction())
                .param("reference", e.reference()).param("original", e.originalId()).param("reason", e.reason())
                .param("day", e.day()).param("pan", e.payerPan()).param("approved", e.approvedBy()).param("by", e.by())
                .param("at", DbTime.of(e.at())).query(UUID.class).single();
        return find(tx, id).orElseThrow();
    }

    public Optional<Payment> find(JdbcClient tx, UUID id) {
        return tx.sql(READ + "where p.id = :id").param("id", id).query(PaymentStore::row).optional();
    }

    /** Newest first. */
    public List<Payment> ofJob(JdbcClient tx, UUID jobId) {
        return tx.sql(READ + "where p.job_id = :job order by p.at desc, p.id desc").param("job", jobId)
                .query(PaymentStore::row).list();
    }

    /** As for bills. The entry of a reversal has a number of the refunds. */
    public List<Found> byNumber(JdbcClient tx, String letters, String year, String last, int most) {
        return tx.sql(BY_NUMBER).param("last", last).param("year", year).param("letters", letters).param("most", most)
                .query((r, n) -> new Found(r.getObject("job_id", UUID.class), r.getString("kind").equals("RECEIPT") ? "RECEIPT" : "REFUND",
                        r.getString("number"), r.getBoolean("reversed"))).list();
    }

    /** Newest first. {@code after} is null for the first page. */
    public List<Payment> newest(JdbcClient tx, Filter f, After after, int count) {
        return tx.sql(READ + """
                where (cast(:job as uuid) is null or p.job_id = :job)
                  and (cast(:from as date) is null or p.business_date >= :from)
                  and (cast(:to as date) is null or p.business_date <= :to)
                  and (cast(:method as text) is null or p.method = :method)
                  and (cast(:id as uuid) is null or (p.at, p.id) < (cast(:at as timestamptz), cast(:id as uuid)))
                order by p.at desc, p.id desc limit :count
                """).param("job", f.jobId()).param("from", f.from()).param("to", f.to()).param("method", f.method())
                .param("id", after == null ? null : after.id()).param("at", after == null ? null : DbTime.of(after.at()))
                .param("count", count).query(PaymentStore::row).list();
    }

    /**
     * Cash received for these jobs, on one day or, with {@code day} null, ever. A reversed payment was never really
     * received. A refund changes nothing: the cash was received all the same.
     */
    public BigDecimal cash(JdbcClient tx, Collection<UUID> jobIds, LocalDate day) {
        return tx.sql("""
                select coalesce(sum(p.amount), 0) from payment p
                where p.job_id = any(:jobs) and p.kind = 'RECEIPT' and p.method = 'CASH'
                  and (cast(:day as date) is null or p.business_date = :day)
                  and not exists (select 1 from payment r where r.original_id = p.id and r.kind = 'REVERSAL')
                """).param("jobs", jobIds.toArray(UUID[]::new)).param("day", day).query(BigDecimal.class).single();
    }

    static Payment row(ResultSet r, int n) throws SQLException {
        return new Payment(r.getObject("id", UUID.class), r.getObject("job_id", UUID.class), r.getString("number"),
                r.getString("kind"), r.getString("method"), r.getBigDecimal("amount"), r.getInt("direction"),
                r.getString("reference"), r.getObject("original_id", UUID.class), r.getString("reason"),
                r.getBoolean("reversed"), r.getObject("business_date", LocalDate.class),
                r.getObject("by_member", UUID.class), DbTime.read(r, "at"));
    }
}
