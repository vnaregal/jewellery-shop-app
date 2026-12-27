package app.jewel.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Every price calculation (LLD 6). Pure code: no database, no clock. */
public final class Pricing {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final BigDecimal TWO_HUNDRED = new BigDecimal("200");

    private Pricing() {
    }

    static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal round3(BigDecimal v) {
        return v.setScale(3, RoundingMode.HALF_UP);
    }

    private static void fieldOk(boolean ok) {
        if (!ok) {
            throw new PricingException("FIELD_INVALID");
        }
    }

    private static boolean nonNegative(BigDecimal... values) {
        for (BigDecimal v : values) {
            if (v != null && v.signum() < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean percent(BigDecimal... values) {
        for (BigDecimal v : values) {
            if (v.signum() < 0 || v.compareTo(HUNDRED) > 0) {
                return false;
            }
        }
        return true;
    }

    private static void checkDiscount(Discount d) {
        fieldOk(nonNegative(d.value()) && (d.kind() != Discount.Kind.PERCENT || percent(d.value())));
    }

    /** One ornament, LLD 6.1 steps 1 to 10. */
    public static ItemResult priceItem(ItemInput in) {
        // 1. Net weight
        BigDecimal net = round3(in.grossWeight().subtract(in.stoneWeight()).subtract(in.otherWeight()));
        if (in.grossWeight().signum() < 0 || in.stoneWeight().signum() < 0 || in.otherWeight().signum() < 0
                || net.signum() <= 0) {
            throw new PricingException("WEIGHT_INVALID");
        }
        fieldOk(in.rate().signum() > 0);
        fieldOk(nonNegative(in.wastage().value(), in.makingRate(), in.minMaking(), in.stoneValue(),
                in.hallmarkCharge(), in.otherCharge()));
        checkDiscount(in.discount());
        fieldOk(percent(in.tax().metal(), in.tax().making(), in.tax().stone(), in.tax().hallmark(), in.tax().other()));
        // 2. Wastage weight
        BigDecimal wastageWeight = in.wastage().kind() == Wastage.Kind.PERCENT
                ? round3(net.multiply(in.wastage().value()).divide(HUNDRED))
                : round3(in.wastage().value());
        // 3-4. Metal and wastage value
        BigDecimal metal = round2(net.multiply(in.rate()));
        BigDecimal wastageValue = round2(wastageWeight.multiply(in.rate()));
        // 5. Making charge, with the minimum
        BigDecimal makingCalc = round2(net.add(wastageWeight).multiply(in.makingRate()));
        boolean minimumUsed = makingCalc.compareTo(in.minMaking()) < 0;
        BigDecimal making = minimumUsed ? round2(in.minMaking()) : makingCalc;
        // 6. Other parts
        BigDecimal stone = round2(in.stoneValue());
        BigDecimal hallmark = round2(in.hallmarkCharge());
        BigDecimal other = round2(in.otherCharge());
        BigDecimal sum = metal.add(wastageValue).add(making).add(stone).add(hallmark).add(other);
        // 7. Discount
        BigDecimal discount = switch (in.discount().kind()) {
            case NONE -> round2(BigDecimal.ZERO);
            case AMOUNT -> round2(in.discount().value());
            case PERCENT -> round2(sum.multiply(in.discount().value()).divide(HUNDRED));
        };
        if (discount.compareTo(sum) > 0) {
            throw new PricingException("DISCOUNT_TOO_HIGH");
        }
        // 8. Subtotal
        BigDecimal subtotal = sum.subtract(discount);
        // 9. GST by rate group, with the discount shared between groups
        TaxRates t = in.tax();
        List<TaxGroup> groups = groupTax(List.of(
                new Component(metal.add(wastageValue), t.metal()),
                new Component(making, t.making()),
                new Component(stone, t.stone()),
                new Component(hallmark, t.hallmark()),
                new Component(other, t.other())), discount);
        BigDecimal cgst = sum(groups, TaxGroup::cgst);
        BigDecimal sgst = sum(groups, TaxGroup::sgst);
        // 10. Item total
        BigDecimal total = subtotal.add(cgst).add(sgst);
        return new ItemResult(net, wastageWeight, metal, wastageValue, making, minimumUsed, stone, discount,
                subtotal, groups, cgst, sgst, total);
    }

    /** A part of a price and the GST percent that applies to it. */
    record Component(BigDecimal amount, BigDecimal rate) {
    }

    static BigDecimal sum(List<TaxGroup> groups, java.util.function.Function<TaxGroup, BigDecimal> f) {
        return groups.stream().map(f).reduce(round2(BigDecimal.ZERO), BigDecimal::add);
    }

    /**
     * LLD 6.1 "Different GST rates": group parts by rate (parts worth nothing are left out), share the discount
     * between groups in proportion to value, give any leftover paisa to the group with the lowest rate, then
     * CGST = SGST = round2(taxable x rate / 200) for each group.
     */
    static List<TaxGroup> groupTax(List<Component> parts, BigDecimal discount) {
        java.util.TreeMap<BigDecimal, BigDecimal> byRate = new java.util.TreeMap<>();
        for (Component c : parts) {
            if (c.amount().signum() > 0) {
                byRate.merge(c.rate().stripTrailingZeros(), c.amount(), BigDecimal::add);
            }
        }
        if (byRate.isEmpty()) {
            byRate.put(parts.get(0).rate().stripTrailingZeros(), round2(BigDecimal.ZERO));
        }
        BigDecimal all = byRate.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        java.util.Map<BigDecimal, BigDecimal> share = new java.util.TreeMap<>();
        BigDecimal given = BigDecimal.ZERO;
        for (var e : byRate.entrySet()) {
            BigDecimal s = all.signum() == 0 ? round2(BigDecimal.ZERO)
                    : round2(discount.multiply(e.getValue()).divide(all, 10, RoundingMode.HALF_UP));
            share.put(e.getKey(), s);
            given = given.add(s);
        }
        // Leftover paisa go to the lowest-rate group, but never more than it can absorb: what does not fit
        // moves on to the next group, so no group's taxable value goes below zero.
        BigDecimal leftover = discount.subtract(given);
        for (var e : byRate.entrySet()) {
            if (leftover.signum() == 0) {
                break;
            }
            BigDecimal current = share.get(e.getKey());
            BigDecimal move = leftover.signum() > 0
                    ? leftover.min(e.getValue().subtract(current))
                    : leftover.negate().min(current).negate();
            share.put(e.getKey(), current.add(move));
            leftover = leftover.subtract(move);
        }
        List<TaxGroup> out = new java.util.ArrayList<>();
        for (var e : byRate.entrySet()) {
            BigDecimal taxable = round2(e.getValue().subtract(share.get(e.getKey())));
            BigDecimal half = round2(taxable.multiply(e.getKey()).divide(TWO_HUNDRED));
            out.add(new TaxGroup(e.getKey(), taxable, half, half));
        }
        return out;
    }

    /** Old gold taken as payment, LLD 6.2. The caller supplies the rate (the server fills in today's). */
    public static OldGoldResult priceOldGold(BigDecimal gross, BigDecimal deduction, BigDecimal lossPercent,
            BigDecimal rate) {
        BigDecimal net = round3(gross.subtract(deduction));
        if (gross.signum() < 0 || deduction.signum() < 0 || net.signum() <= 0) {
            throw new PricingException("WEIGHT_INVALID");
        }
        fieldOk(rate.signum() > 0 && percent(lossPercent));
        BigDecimal payable = round3(net.multiply(HUNDRED.subtract(lossPercent)).divide(HUNDRED));
        return new OldGoldResult(net, payable, round2(payable.multiply(rate)));
    }

    /** An amount that includes GST (credit note amount, repair checking charge), LLD 6.2. */
    public static InclusiveSplit splitInclusive(BigDecimal amount, BigDecimal gstRate) {
        fieldOk(amount.signum() >= 0 && percent(gstRate));
        BigDecimal half = round2(amount.multiply(gstRate)
                .divide(TWO.multiply(HUNDRED.add(gstRate)), 10, RoundingMode.HALF_UP));
        return new InclusiveSplit(round2(amount.subtract(half).subtract(half)), half, half);
    }

    /** A repair charge, LLD 6.2: labour + added gold + parts + other - discount, then GST by rate group. */
    public static RepairResult priceRepair(RepairInput in) {
        if (in.intakeWeight().signum() < 0 || in.addedGoldWeight().signum() < 0) {
            throw new PricingException("WEIGHT_INVALID");
        }
        fieldOk(in.labourFixed() != null || in.labourPerGram() != null);
        fieldOk(nonNegative(in.labourFixed(), in.labourPerGram(), in.parts(), in.other()));
        fieldOk(in.addedGoldWeight().signum() == 0 || in.goldRate().signum() > 0);
        checkDiscount(in.discount());
        fieldOk(percent(in.gstLabour(), in.gstMetal(), in.gstParts(), in.gstOther()));
        BigDecimal labour = in.labourFixed() != null ? round2(in.labourFixed())
                : round2(in.intakeWeight().multiply(in.labourPerGram()));
        BigDecimal gold = round2(in.addedGoldWeight().multiply(in.goldRate()));
        BigDecimal parts = round2(in.parts());
        BigDecimal other = round2(in.other());
        BigDecimal sum = labour.add(gold).add(parts).add(other);
        BigDecimal discount = switch (in.discount().kind()) {
            case NONE -> round2(BigDecimal.ZERO);
            case AMOUNT -> round2(in.discount().value());
            case PERCENT -> round2(sum.multiply(in.discount().value()).divide(HUNDRED));
        };
        if (discount.compareTo(sum) > 0) {
            throw new PricingException("DISCOUNT_TOO_HIGH");
        }
        BigDecimal subtotal = sum.subtract(discount);
        List<TaxGroup> groups = groupTax(List.of(
                new Component(labour, in.gstLabour()),
                new Component(gold, in.gstMetal()),
                new Component(parts, in.gstParts()),
                new Component(other, in.gstOther())), discount);
        BigDecimal cgst = sum(groups, TaxGroup::cgst);
        BigDecimal sgst = sum(groups, TaxGroup::sgst);
        BigDecimal total = subtotal.add(cgst).add(sgst);
        return new RepairResult(labour, gold, parts, other, discount, subtotal, groups, cgst, sgst, total,
                total.setScale(0, RoundingMode.HALF_UP).setScale(2));
    }

    /** Bill totals: add the items, then round the exact sum once to the nearest rupee (half up). */
    public static InvoiceTotals invoiceTotals(List<ItemResult> items) {
        BigDecimal taxable = items.stream().map(ItemResult::subtotal).reduce(round2(BigDecimal.ZERO), BigDecimal::add);
        BigDecimal cgst = items.stream().map(ItemResult::cgst).reduce(round2(BigDecimal.ZERO), BigDecimal::add);
        BigDecimal sgst = items.stream().map(ItemResult::sgst).reduce(round2(BigDecimal.ZERO), BigDecimal::add);
        BigDecimal exact = taxable.add(cgst).add(sgst);
        BigDecimal total = exact.setScale(0, RoundingMode.HALF_UP).setScale(2);
        return new InvoiceTotals(taxable, cgst, sgst, total.subtract(exact), total);
    }
}
