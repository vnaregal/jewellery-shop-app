package app.jewel.billing;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Takes the next document number from a locked counter row (LLD 5.1, ADR-10).
 * Call it inside a {@code TenantTx.run}: the row stays locked until that transaction commits or rolls back,
 * so two bills in one shop never share a number, and a failed save gives its number back.
 * Who asks first gets the next number. Waiting for the row alone has no order: under load one bill could wait until
 * all the others had passed it. So everybody queues for a lock with the same lifetime first.
 */
public final class Numbering {

    public long next(JdbcClient tx, UUID tenantId, DocType type, String period) {
        if (type.yearly() ? !period.matches("\\d{2}-\\d{2}") : !period.equals("ALL")) {
            throw new IllegalArgumentException(type + " cannot use period " + period);
        }
        tx.sql("select pg_advisory_xact_lock(hashtext(:shop), hashtext(:series))").param("shop", tenantId.toString())
                .param("series", type + " " + period).query().singleRow();
        return tx.sql("""
                INSERT INTO number_series (tenant_id, doc_type, period, last_no)
                VALUES (:tenant, :type, :period, :first)
                ON CONFLICT (tenant_id, doc_type, period)
                DO UPDATE SET last_no = number_series.last_no + 1
                RETURNING last_no
                """)
                .param("tenant", tenantId).param("type", type.name()).param("period", period).param("first", type.first())
                .query(Long.class).single();
    }

    /** The period follows the document type: the financial year of {@code date}, or ALL. */
    public long next(JdbcClient tx, UUID tenantId, DocType type, LocalDate date) {
        return next(tx, tenantId, type, type.yearly() ? financialYear(date) : "ALL");
    }

    /** Indian financial year (1 April to 31 March) written as "26-27". */
    public static String financialYear(LocalDate date) {
        int start = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return "%02d-%02d".formatted(start % 100, (start + 1) % 100);
    }
}
