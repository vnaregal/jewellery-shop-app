package app.jewel.orders.internal;

import app.jewel.audit.Audit;
import app.jewel.billing.Bills;
import app.jewel.jobs.Job;
import app.jewel.jobs.Jobs;
import app.jewel.jobs.Work;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.signin.Principal;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Gives the finished order to the customer (FR-ORD-14). */
@Component
public class Handover {

    private static final String DELIVERED = "DELIVERED";
    private static final BigDecimal NOTHING = new BigDecimal("0.00");

    private final Jobs jobs;
    private final Bills bills;
    private final Work work;
    private final Audit audit;
    private final Clock clock;

    Handover(Jobs jobs, Bills bills, Work work, Audit audit, Clock clock) {
        this.jobs = jobs;
        this.bills = bills;
        this.work = work;
        this.audit = audit;
        this.clock = clock;
    }

    /** All items together, with their bill. Less than one rupee left counts as paid (L2). */
    public void deliver(JdbcClient tx, Principal person, UUID orderId, Fields f) {
        int version = f.version();
        String recipient = f.text("recipient", null, 100, Need.REQUIRED);
        BigDecimal approved = f.decimal("approvedCredit", null, 12, 2, Need.OPTIONAL);
        f.check();
        if (approved != null && person.role() != Role.OWNER) {
            throw new ApiException(403, "OWNER_ONLY");
        }
        Job order = jobs.lock(tx, Orders.TYPE, orderId);
        if (!order.status().equals("READY")) {
            throw new ApiException(409, "STEP_NOT_ALLOWED");
        }
        if (order.version() != version) {
            throw ApiException.versionChanged();
        }
        if (bills.active(tx, orderId).isEmpty()) {
            throw new ApiException(409, "BILL_NEEDED");
        }
        BigDecimal due = jobs.balance(tx, orderId).due();
        boolean open = due.compareTo(BigDecimal.ONE) >= 0;
        if (open && (approved == null || approved.compareTo(due) != 0)) { // the owner saw another amount, or none
            throw new ApiException(409, "BALANCE_DUE", Map.of("due", due));
        }
        BigDecimal credit = open ? due : NOTHING;
        jobs.deliver(tx, person.tenantId(), orderId, recipient, credit, open ? person.membershipId() : null,
                person.membershipId());
        work.endAll(tx, orderId);
        jobs.save(tx, order.closed(DELIVERED, null, clock.instant()));
        jobs.step(tx, person.tenantId(), orderId, null, order.status(), DELIVERED, null, person.membershipId());
        audit.record(tx, person.tenantId(), person.membershipId(), "ORDER_DELIVERED", "job", orderId,
                Map.of("status", order.status()), Map.of("status", DELIVERED, "credit", credit), null);
    }
}
