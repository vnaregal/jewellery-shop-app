package app.jewel.orders.internal;

import app.jewel.jobs.PriceInput;
import app.jewel.jobs.Stone;
import app.jewel.setup.Carat;
import app.jewel.setup.OrnamentTypes.OrnamentType;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Reads items from a request. A value that was not sent is the one the item has now, else the usual charge of its
 * ornament type, else zero. Call {@code Fields.check} before using what was read.
 */
public final class ItemReader {

    private static final Pattern WASTAGE = Pattern.compile("PERCENT|GRAMS");
    private static final Pattern DISCOUNT = Pattern.compile("AMOUNT|PERCENT");
    private static final Pattern WEIGHT_UNIT = Pattern.compile("GRAM|CARAT");
    private static final Pattern HUID = Pattern.compile("[A-Z0-9]{6}");
    private static final BigDecimal NO_WEIGHT = new BigDecimal("0.000");
    private static final BigDecimal NO_MONEY = new BigDecimal("0.00");
    private static final BigDecimal ALL = new BigDecimal("100");
    private static final int MOST_STONES = 50;

    private final Map<UUID, OrnamentType> types;
    private final Map<UUID, Carat> carats;

    public ItemReader(Map<UUID, OrnamentType> types, Map<UUID, Carat> carats) {
        this.types = types;
        this.carats = carats;
    }

    /** Only what the price needs. */
    public ItemRequest forPrice(Fields f) {
        return read(f, null, null, false);
    }

    /** {@code now} and {@code price} are null for a new item. */
    public ItemRequest forOrder(Fields f, Item now, PriceInput price) {
        return read(f, now, price, true);
    }

    private ItemRequest read(Fields f, Item now, PriceInput price, boolean texts) {
        UUID category = f.id("categoryId", now == null ? null : now.categoryId());
        boolean sameType = now != null && now.categoryId().equals(category);
        OrnamentType type = category == null ? null : types.get(category);
        if (category != null && !sameType && (type == null || !type.active())) {
            f.invalid("categoryId");
        }
        UUID carat = f.id("caratId", now == null ? null : now.caratId());
        if (carat != null && !(now != null && now.caratId().equals(carat))
                && (carats.get(carat) == null || !carats.get(carat).active())) {
            f.invalid("caratId");
        }
        // The usual charges are those of the time the item was added, so they stay when the type changes later.
        Charges usual = sameType ? Charges.of(price) : type == null ? Charges.NONE : Charges.of(type);
        return new ItemRequest(now == null ? null : now.id(), category, carat, texts ? description(f, now) : null,
                texts ? designNotes(f, now) : null, texts ? promisedOn(f, now) : null, price(f, price, usual), usual,
                reason(f));
    }

    static String description(Fields f, Item now) {
        return f.text("description", now == null ? null : now.description(), 200, Need.REQUIRED);
    }

    static String designNotes(Fields f, Item now) {
        return f.address("designNotes", now == null ? null : now.designNotes(), 2000, Need.OPTIONAL);
    }

    static LocalDate promisedOn(Fields f, Item now) {
        return f.date("promisedOn", now == null ? null : now.promisedOn(), Need.OPTIONAL);
    }

    /** The code laser-marked on hallmarked gold. */
    static String huid(Fields f, Item now) {
        return f.code("huid", now.huid(), HUID, Need.OPTIONAL);
    }

    public static String reason(Fields f) {
        return f.text("reason", null, 500, Need.OPTIONAL);
    }

    /** {@code now} is null for a new item. */
    static PriceInput price(Fields f, PriceInput now, Charges usual) {
        BigDecimal gross = f.decimal("grossWeight", now == null ? null : now.gross(), 9, 3, Need.REQUIRED);
        BigDecimal stoneWeight = f.decimal("stoneWeight", now == null ? null : now.stoneWeight(), 9, 3, Need.OPTIONAL);
        BigDecimal otherWeight = f.decimal("otherWeight", now == null ? null : now.otherWeight(), 9, 3, Need.OPTIONAL);
        String wastageType = f.matching("wastageType", usual.wastageType(), WASTAGE, Need.REQUIRED);
        BigDecimal wastage = f.decimal("wastageValue", usual.wastageValue(), 9, 3, Need.REQUIRED);
        // 8% must not silently become 8 grams.
        if (wastageType != null && !wastageType.equals(usual.wastageType()) && !f.sent("wastageValue")
                || "PERCENT".equals(wastageType) && wastage != null && wastage.compareTo(ALL) > 0) {
            f.invalid("wastageValue");
        }
        BigDecimal making = f.decimal("makingRate", usual.makingRate(), 12, 2, Need.REQUIRED);
        BigDecimal minimum = f.decimal("minMaking", usual.minMaking(), 12, 2, Need.REQUIRED);

        List<Stone> stones = now == null ? List.of() : now.stones();
        BigDecimal stoneValue = now == null ? NO_MONEY : now.stoneValue();
        if (f.given("stones")) {
            if (f.given("stoneValue")) {
                f.invalid("stoneValue");
            }
            stones = f.list("stones", 0, MOST_STONES).stream().map(ItemReader::stone).toList();
            stoneValue = stones.stream().map(Stone::value).filter(Objects::nonNull).reduce(NO_MONEY, BigDecimal::add);
        } else if (f.given("stoneValue")) {
            stones = List.of();
            stoneValue = f.decimal("stoneValue", null, 12, 2, Need.REQUIRED);
        }
        BigDecimal hallmark = f.decimal("hallmarkCharge", now == null ? null : now.hallmark(), 12, 2, Need.OPTIONAL);
        BigDecimal other = f.decimal("otherCharge", now == null ? null : now.other(), 12, 2, Need.OPTIONAL);

        String discountType = f.matching("discountType", now == null ? null : now.discountType(), DISCOUNT, Need.OPTIONAL);
        BigDecimal discount = f.decimal("discountValue", now == null ? null : now.discountValue(), 12, 2, Need.OPTIONAL);
        boolean typeChanged = !Objects.equals(discountType, now == null ? null : now.discountType());
        if (discountType == null) {
            if (discount != null && discount.signum() > 0 && f.given("discountValue")) {
                f.invalid("discountType");
            }
            discount = NO_MONEY;
        } else if (discount == null || typeChanged && !f.given("discountValue")
                || discountType.equals("PERCENT") && discount.compareTo(ALL) > 0) {
            f.invalid("discountValue");
        } else if (discount.signum() == 0) {
            discountType = null;
        }
        return new PriceInput(gross, orZero(stoneWeight, NO_WEIGHT), orZero(otherWeight, NO_WEIGHT), wastageType, wastage,
                making, minimum, stoneValue, stones, orZero(hallmark, NO_MONEY), orZero(other, NO_MONEY), discountType,
                discount);
    }

    private static Stone stone(Fields f) {
        Integer pieces = f.given("pieces") ? f.integer("pieces", null, 1, 100_000) : null;
        return new Stone(f.text("name", null, 100, Need.REQUIRED), pieces,
                f.decimal("weight", null, 9, 3, Need.OPTIONAL), f.matching("weightUnit", "GRAM", WEIGHT_UNIT, Need.REQUIRED),
                f.decimal("value", null, 12, 2, Need.REQUIRED));
    }

    private static BigDecimal orZero(BigDecimal value, BigDecimal zero) {
        return value == null ? zero : value;
    }

    /** A date that is entered or changed may not have passed. One that was good when it was entered may stay. */
    static void checkDate(LocalDate next, LocalDate now, LocalDate today) {
        if (next != null && !next.equals(now) && next.isBefore(today)) {
            throw new ApiException(400, "DATE_IN_PAST", Map.of("date", next));
        }
    }
}
