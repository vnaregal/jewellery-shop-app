package app.jewel.billing.internal;

import app.jewel.jobs.PriceView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * An issued bill. Everything on it is a copy of that day: later changes of the shop, the customer or the order do not
 * reach it (FR-INV-03).
 */
public record Bill(UUID id, UUID jobId, String number, String status, String title, LocalDate invoiceDate, LocalDate dueDate,
        ShopCopy shop, CustomerCopy customer, String placeOfSupply, boolean reverseCharge, BigDecimal taxableValue,
        BigDecimal cgst, BigDecimal sgst, BigDecimal roundOff, BigDecimal total, UUID replacesId, UUID issuedBy,
        Instant issuedAt, Instant cancelledAt, UUID cancelledBy, String cancelReason) {

    /** Without a GST number the bill is a plain invoice. The other values but name, address and phone may be null too. */
    public record ShopCopy(String legalName, String address, String stateCode, String phone, String email, String gstin,
            String pan, String upiId, List<String> billTerms) {
        @Override
        public String toString() {
            return "ShopCopy";
        }
    }

    /** The PAN is kept for the shop's accounts and shown to nobody. */
    public record CustomerCopy(UUID id, String name, String address, String deliveryAddress, String stateCode, String mobile,
            String gstin, String pan) {
        @Override
        public String toString() {
            return "CustomerCopy[" + id + "]";
        }
    }

    /** The item a line belongs to, as it was on that day. An item has one line for each GST rate. */
    public record ItemCopy(UUID itemId, String name, String nameKn, String carat, BigDecimal fineness, String huid,
            PriceView price) {
    }

    public record Line(int lineNo, UUID calculationId, String hsn, String description, ItemCopy item, BigDecimal discount,
            BigDecimal gstRate, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal total) {
        @Override
        public String toString() {
            return "Line[" + lineNo + "]";
        }
    }

    boolean active() {
        return status.equals("ISSUED");
    }

    @Override
    public String toString() {
        return "Bill[" + id + ", " + status + "]";
    }
}
