package app.jewel.billing;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Takes the next document number from a locked counter row (LLD 5.1, ADR-10).
 * Call it inside a {@code TenantTx.run}: the row stays locked until that transaction commits or rolls back,
 * so two bills in one shop never share a number, and a failed save gives its number back.
 */
public final class Numbering {

    public long next(JdbcClient tx, UUID tenantId, DocType type, String period) {
        return tx.sql("""
                INSERT INTO number_series (tenant_id, doc_type, period, last_no)
                VALUES (:tenant, :type, :period, 1)
                ON CONFLICT (tenant_id, doc_type, period)
                DO UPDATE SET last_no = number_series.last_no + 1
                RETURNING last_no
                """)
                .param("tenant", tenantId).param("type", type.name()).param("period", period)
                .query(Long.class).single();
    }

    /** Indian financial year (1 April to 31 March) written as "26-27". */
    public static String financialYear(LocalDate date) {
        int start = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return "%02d-%02d".formatted(start % 100, (start + 1) % 100);
    }
}
