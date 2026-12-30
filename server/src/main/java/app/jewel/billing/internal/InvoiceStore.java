package app.jewel.billing.internal;

import app.jewel.billing.Bills.Found;
import app.jewel.billing.internal.Bill.CustomerCopy;
import app.jewel.billing.internal.Bill.ItemCopy;
import app.jewel.billing.internal.Bill.Line;
import app.jewel.billing.internal.Bill.ShopCopy;
import app.jewel.shared.time.DbTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class InvoiceStore {

    public record After(Instant issuedAt, UUID id) {
    }

    /** Each of these may be null. */
    public record Filter(UUID jobId, LocalDate from, LocalDate to, String status) {
    }

    /** Its first condition must be one that an index can answer under row level security: see V7. */
    static final String BY_NUMBER = """
            select job_id, number, status from invoice
            where last_part = :last
              and (cast(:year as text) is null or split_part(number, '/', 2) = :year)
              and (cast(:letters as text) is null or upper(split_part(number, '/', 1)) = :letters)
            order by issued_at desc, id desc limit :most
            """;

    private final JsonMapper json;

    InvoiceStore(JsonMapper json) {
        this.json = json;
    }

    public UUID add(JdbcClient tx, UUID tenantId, String financialYear, Bill b, List<Line> lines) {
        UUID id = tx.sql("""
                insert into invoice (tenant_id, job_id, number, financial_year, invoice_date, due_date, title, shop_copy,
                    customer_copy, customer_gstin, place_of_supply, reverse_charge, taxable_value, cgst, sgst, round_off,
                    total, replaces_id, issued_by, issued_at)
                values (:t, :job, :number, :year, :day, :due, :title, cast(:shop as jsonb),
                    cast(:customer as jsonb), :gstin, :place, :reverse, :taxable, :cgst, :sgst, :round,
                    :total, :replaces, :by, :at) returning id
                """).param("t", tenantId).param("job", b.jobId()).param("number", b.number()).param("year", financialYear)
                .param("day", b.invoiceDate()).param("due", b.dueDate()).param("title", b.title())
                .param("shop", json.writeValueAsString(b.shop())).param("customer", json.writeValueAsString(b.customer()))
                .param("gstin", b.customer().gstin()).param("place", b.placeOfSupply()).param("reverse", b.reverseCharge())
                .param("taxable", b.taxableValue()).param("cgst", b.cgst()).param("sgst", b.sgst()).param("round", b.roundOff())
                .param("total", b.total()).param("replaces", b.replacesId()).param("by", b.issuedBy())
                .param("at", DbTime.of(b.issuedAt())).query(UUID.class).single();
        for (Line l : lines) {
            tx.sql("""
                    insert into invoice_line (tenant_id, invoice_id, line_no, calculation_id, hsn_sac, description, details,
                        discount, gst_rate, taxable_value, cgst, sgst, total)
                    values (:t, :invoice, :no, :calculation, :hsn, :description, cast(:details as jsonb),
                        :discount, :rate, :taxable, :cgst, :sgst, :total)
                    """).param("t", tenantId).param("invoice", id).param("no", l.lineNo()).param("calculation", l.calculationId())
                    .param("hsn", l.hsn()).param("description", l.description()).param("details", json.writeValueAsString(l.item()))
                    .param("discount", l.discount()).param("rate", l.gstRate()).param("taxable", l.taxableValue())
                    .param("cgst", l.cgst()).param("sgst", l.sgst()).param("total", l.total()).update();
        }
        return id;
    }

    public Optional<Bill> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from invoice where id = :id").param("id", id).query(this::row).optional();
    }

    /** Newest first. At most the first one is active. */
    public List<Bill> ofJob(JdbcClient tx, UUID jobId) {
        return tx.sql("select * from invoice where job_id = :job order by issued_at desc, id desc").param("job", jobId)
                .query(this::row).list();
    }

    public Optional<Bill> active(JdbcClient tx, UUID jobId) {
        return tx.sql("select * from invoice where job_id = :job and status = 'ISSUED'").param("job", jobId)
                .query(this::row).optional();
    }

    /** Jobs that had a bill and have none now. */
    public Set<UUID> withoutActive(JdbcClient tx) {
        // Starts from the few bills that are not active, so it does not read every bill of the shop.
        return new HashSet<>(tx.sql("""
                select distinct i.job_id from invoice i where i.status <> 'ISSUED'
                  and not exists (select 1 from invoice a where a.job_id = i.job_id and a.status = 'ISSUED')
                """).query(UUID.class).list());
    }

    /** Newest first. {@code last} is the last part of the number as it is printed; {@code letters} and {@code year} may be null. */
    public List<Found> byNumber(JdbcClient tx, String letters, String year, String last, int most) {
        return tx.sql(BY_NUMBER).param("last", last).param("year", year).param("letters", letters).param("most", most)
                .query((r, n) -> new Found(r.getObject("job_id", UUID.class), "BILL", r.getString("number"),
                        r.getString("status").equals("CANCELLED"))).list();
    }

    /** Those of these jobs that had a bill and have none now. */
    public Set<UUID> withoutActive(JdbcClient tx, Collection<UUID> jobIds) {
        return new HashSet<>(tx.sql("""
                select job_id from invoice where job_id = any(:ids) group by job_id having bool_and(status <> 'ISSUED')
                """).param("ids", jobIds.toArray(UUID[]::new)).query(UUID.class).list());
    }

    /** False when it was no longer active. */
    public boolean cancel(JdbcClient tx, UUID id, String reason, UUID by, Instant at) {
        return tx.sql("""
                update invoice set status = 'CANCELLED', cancelled_at = :at, cancelled_by = :by, cancel_reason = :reason
                where id = :id and status = 'ISSUED'
                """).param("at", DbTime.of(at)).param("by", by).param("reason", reason).param("id", id).update() == 1;
    }

    public List<Line> lines(JdbcClient tx, UUID invoiceId) {
        return tx.sql("select * from invoice_line where invoice_id = :id order by line_no").param("id", invoiceId)
                .query((r, n) -> new Line(r.getInt("line_no"), r.getObject("calculation_id", UUID.class), r.getString("hsn_sac"),
                        r.getString("description"), json.readValue(r.getString("details"), ItemCopy.class),
                        r.getBigDecimal("discount"), r.getBigDecimal("gst_rate"), r.getBigDecimal("taxable_value"),
                        r.getBigDecimal("cgst"), r.getBigDecimal("sgst"), r.getBigDecimal("total"))).list();
    }

    /** Newest first. {@code after} is null for the first page. */
    public List<Bill> newest(JdbcClient tx, Filter f, After after, int count) {
        return tx.sql("""
                select * from invoice
                where (cast(:job as uuid) is null or job_id = :job)
                  and (cast(:from as date) is null or invoice_date >= :from)
                  and (cast(:to as date) is null or invoice_date <= :to)
                  and (cast(:status as text) is null or status = :status)
                  and (cast(:id as uuid) is null or (issued_at, id) < (cast(:at as timestamptz), cast(:id as uuid)))
                order by issued_at desc, id desc limit :count
                """).param("job", f.jobId()).param("from", f.from()).param("to", f.to()).param("status", f.status())
                .param("id", after == null ? null : after.id()).param("at", after == null ? null : DbTime.of(after.issuedAt()))
                .param("count", count).query(this::row).list();
    }

    private Bill row(ResultSet r, int n) throws SQLException {
        return new Bill(r.getObject("id", UUID.class), r.getObject("job_id", UUID.class), r.getString("number"),
                r.getString("status"), r.getString("title"), r.getObject("invoice_date", LocalDate.class),
                r.getObject("due_date", LocalDate.class), json.readValue(r.getString("shop_copy"), ShopCopy.class),
                json.readValue(r.getString("customer_copy"), CustomerCopy.class), r.getString("place_of_supply"),
                r.getBoolean("reverse_charge"), r.getBigDecimal("taxable_value"), r.getBigDecimal("cgst"),
                r.getBigDecimal("sgst"), r.getBigDecimal("round_off"), r.getBigDecimal("total"),
                r.getObject("replaces_id", UUID.class), r.getObject("issued_by", UUID.class), DbTime.read(r, "issued_at"),
                DbTime.read(r, "cancelled_at"), r.getObject("cancelled_by", UUID.class), r.getString("cancel_reason"));
    }
}
