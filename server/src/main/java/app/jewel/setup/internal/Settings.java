package app.jewel.setup.internal;

import java.math.BigDecimal;
import java.util.List;

/** One row of shop_settings, without the switch for late sales (L1), which stays off. */
public record Settings(String legalName, String address, String stateCode, String phone, String email, String gstin,
        String pan, String upiId, List<String> billTerms, String billPrefix, int dueDays, int invoiceCancelDays,
        String repairSac, BigDecimal staffDiscountLimit, boolean staffCanEnterRates, boolean staffCanViewReports,
        boolean staffCanChangeCharges, BigDecimal cashLimit, LimitAction cashLimitAction, BigDecimal panLimit,
        int version) {

    public enum LimitAction { WARN, BLOCK }

    /** Holds a PAN and a GST number, so it must not reach a log by accident. */
    @Override
    public String toString() {
        return "Settings[version=" + version + "]";
    }
}
