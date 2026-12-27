package app.jewel.billing;

/**
 * Kinds of numbered document; names match number_series.doc_type (LLD 5.1).
 * Orders, repairs and sales start at 1001 and never restart; the others start at 1 in each financial year.
 */
public enum DocType {
    ORDER(1001, false), REPAIR(1001, false), SALE(1001, false),
    INVOICE(1, true), CREDIT_NOTE(1, true), RECEIPT(1, true), REFUND(1, true);

    private final int first;
    private final boolean yearly;

    DocType(int first, boolean yearly) {
        this.first = first;
        this.yearly = yearly;
    }

    public int first() {
        return first;
    }

    public boolean yearly() {
        return yearly;
    }
}
