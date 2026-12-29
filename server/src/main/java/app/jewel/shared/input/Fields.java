package app.jewel.shared.input;

import app.jewel.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Reads the body of a create or change call. Each method takes the value the record has now, null for a new one,
 * and returns it when the field was not sent, so both kinds of call follow the same rules.
 * Bad fields are collected: call {@link #check()} before using anything that was read.
 */
public final class Fields {

    public enum Need { REQUIRED, OPTIONAL }

    private static final Pattern NUMBER = Pattern.compile("[0-9]+(\\.[0-9]+)?");

    private final JsonNode body;
    private final Map<String, String> bad;
    /** Where this record is in the request, such as {@code items[0].}; empty for the whole body. */
    private final String place;

    private Fields(JsonNode body, Map<String, String> bad, String place) {
        this.body = body;
        this.bad = bad;
        this.place = place;
    }

    public static Fields of(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(400, "FIELD_INVALID");
        }
        return new Fields(body, new LinkedHashMap<>(), "");
    }

    /**
     * The records of a list, each read in the same way. Their bad fields are reported with those of this body, with
     * names such as {@code items[0].weight}. The list may not be left out.
     */
    public List<Fields> list(String name, int min, int max) {
        JsonNode list = body.get(name);
        if (list == null || list.isNull()) {
            bad.put(place + name, "REQUIRED");
            return List.of();
        }
        List<Fields> out = new ArrayList<>();
        if (list.isArray() && list.size() >= min && list.size() <= max) {
            for (JsonNode record : list) {
                if (record.isObject()) {
                    out.add(new Fields(record, bad, place + name + "[" + out.size() + "]."));
                }
            }
        }
        if (!list.isArray() || out.isEmpty() && min > 0 || out.size() != list.size()) {
            invalid(name);
            return List.of();
        }
        return out;
    }

    /** Throws one error that names every field that cannot be used. */
    public void check() {
        if (!bad.isEmpty()) {
            throw ApiException.invalidFields(bad);
        }
    }

    public boolean sent(String name) {
        return body.has(name);
    }

    /** Sent, and not as null. */
    public boolean given(String name) {
        return body.hasNonNull(name);
    }

    /** For a field that may not be changed by this call. */
    public void refuse(String name) {
        if (sent(name)) {
            invalid(name);
        }
    }

    public void invalid(String name) {
        bad.put(place + name, "INVALID");
    }

    /** One line of text, without spaces around it. Blank counts as empty. */
    public String text(String name, String now, int max, Need need) {
        return read(name, now, need, n -> plain(n, max, false));
    }

    /** Like {@link #text}, but may have several lines. */
    public String address(String name, String now, int max, Need need) {
        return read(name, now, need, n -> plain(n, max, true));
    }

    public String matching(String name, String now, Pattern pattern, Need need) {
        return read(name, now, need, n -> {
            String typed = plain(n, 200, false);
            return typed != null && pattern.matcher(typed).matches() ? typed : null;
        });
    }

    /** Like {@link #matching}, for a code that is always written in capitals. */
    public String code(String name, String now, Pattern pattern, Need need) {
        return read(name, now, need, n -> {
            String typed = plain(n, 200, false);
            String code = typed == null ? "" : typed.toUpperCase(Locale.ROOT);
            return pattern.matcher(code).matches() ? code : null;
        });
    }

    public String mobile(String name, String now, Need need) {
        return read(name, now, need, n -> n.isString() ? Mobile.normalise(n.stringValue()) : null);
    }

    /** Zero or more, sent as text. Has at most this many digits before and after the point. */
    public BigDecimal decimal(String name, BigDecimal now, int whole, int decimals, Need need) {
        return read(name, now, need, n -> {
            String typed = plain(n, 30, false);
            if (typed == null || !NUMBER.matcher(typed).matches()) {
                return null;
            }
            BigDecimal value = new BigDecimal(typed);
            return value.scale() > decimals || value.precision() - value.scale() > whole ? null : value.setScale(decimals);
        });
    }

    public Integer integer(String name, Integer now, int min, int max) {
        return read(name, now, Need.REQUIRED,
                n -> n.isInt() && n.intValue() >= min && n.intValue() <= max ? n.intValue() : null);
    }

    public Boolean flag(String name, Boolean now) {
        return read(name, now, Need.REQUIRED, n -> n.isBoolean() ? n.booleanValue() : null);
    }

    public LocalDate date(String name, LocalDate now) {
        return date(name, now, Need.REQUIRED);
    }

    public LocalDate date(String name, LocalDate now, Need need) {
        return read(name, now, need, n -> {
            if (!n.isString() || !n.stringValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                return null;
            }
            try {
                return LocalDate.parse(n.stringValue());
            } catch (DateTimeParseException e) {
                return null;
            }
        });
    }

    public UUID id(String name, UUID now) {
        return id(name, now, Need.REQUIRED);
    }

    public UUID id(String name, UUID now, Need need) {
        return read(name, now, need, n -> n.isString() ? Ids.parse(n.stringValue()) : null);
    }

    public <E extends Enum<E>> E choice(String name, E now, Class<E> type) {
        return read(name, now, Need.REQUIRED, n -> {
            for (E e : type.getEnumConstants()) {
                if (n.isString() && e.name().equals(n.stringValue())) {
                    return e;
                }
            }
            return null;
        });
    }

    /** A list of single lines. Empty lines are left out. */
    public List<String> lines(String name, List<String> now, int maxLines, int maxLength) {
        return read(name, now, Need.REQUIRED, n -> {
            if (!n.isArray()) {
                return null;
            }
            List<String> out = new ArrayList<>();
            for (JsonNode line : n) {
                String text = plain(line, maxLength, false);
                if (text == null) {
                    return null;
                }
                if (!text.isEmpty()) {
                    out.add(text);
                }
            }
            return out.size() > maxLines ? null : List.copyOf(out);
        });
    }

    /** The version the caller read. Needed by every change. */
    public int version() {
        Integer version = integer("version", null, 0, Integer.MAX_VALUE);
        return version == null ? -1 : version;
    }

    /** {@code convert} returns null for a value that cannot be used. */
    private <T> T read(String name, T now, Need need, Function<JsonNode, T> convert) {
        JsonNode node = body.get(name);
        if (node == null && now != null) {
            return now;
        }
        if (node == null || node.isNull() || node.isString() && node.stringValue().isBlank()) {
            if (need == Need.REQUIRED) {
                bad.put(place + name, "REQUIRED");
            }
            return null;
        }
        T value;
        try {
            value = convert.apply(node);
        } catch (ApiException e) {
            value = null;
        }
        if (value == null) {
            invalid(name);
        }
        return value;
    }

    private static String plain(JsonNode node, int max, boolean severalLines) {
        if (!node.isString()) {
            return null;
        }
        String text = node.stringValue().strip();
        if (severalLines) {
            text = text.replace("\r\n", "\n");
        }
        return text.codePointCount(0, text.length()) <= max && Text.isStorable(text, severalLines) ? text : null;
    }
}
