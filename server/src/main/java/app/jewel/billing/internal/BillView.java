package app.jewel.billing.internal;

import app.jewel.billing.internal.Bill.ShopCopy;
import app.jewel.jobs.Jobs.Balance;
import app.jewel.jobs.PriceView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A bill as owner and staff see it. The payments and the balance are those of the job now; everything else is as it was
 * on the day of the bill.
 */
public record BillView(UUID id, UUID jobId, String jobNumber, String number, String status, String title,
        LocalDate invoiceDate, LocalDate dueDate, ShopCopy shop, Customer customer, String placeOfSupply,
        boolean reverseCharge, List<Line> lines, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst,
        BigDecimal roundOff, BigDecimal total, String totalInWords, UUID replacesId, String issuedBy, Instant issuedAt,
        Instant cancelledAt, String cancelledBy, String cancelReason, List<PaymentView> payments, Balance balance) {

    /** Without the PAN. */
    public record Customer(UUID id, String name, String address, String deliveryAddress, String stateCode, String mobile,
            String gstin) {
        @Override
        public String toString() {
            return "Customer[" + id + "]";
        }
    }

    /** {@code price} is the price of the whole item, and is the same on each of its lines. */
    public record Line(int lineNo, UUID itemId, String name, String nameKn, String description, String hsn, int quantity,
            String carat, BigDecimal fineness, String huid, PriceView price, BigDecimal discount, BigDecimal gstRate,
            BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal total) {
        @Override
        public String toString() {
            return "Line[" + lineNo + "]";
        }
    }

    /** What a list shows. */
    public record Row(UUID id, UUID jobId, String jobNumber, String number, LocalDate invoiceDate, String customerName,
            BigDecimal total, String status) {
        @Override
        public String toString() {
            return "Row[" + id + "]";
        }
    }

    @Override
    public String toString() {
        return "BillView[" + id + "]";
    }
}
