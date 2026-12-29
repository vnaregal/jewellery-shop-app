package app.jewel.billing.internal;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The questions this person has already answered with "go on", by their error codes (LLD 8.10). */
public final class Acknowledged {

    private final Set<String> confirmed;
    private final Set<String> used = new TreeSet<>();

    private Acknowledged(Set<String> confirmed) {
        this.confirmed = confirmed;
    }

    public static Acknowledged read(Fields f, String... allowed) {
        List<String> sent = f.lines("acknowledge", List.of(), 10, 40);
        if (sent != null && !List.of(allowed).containsAll(sent)) {
            f.invalid("acknowledge");
        }
        return new Acknowledged(sent == null ? Set.of() : Set.copyOf(sent));
    }

    /** Goes on when the person may confirm this and did. Otherwise asks, or refuses for good. */
    public void ask(String code, boolean canConfirm, Map<String, Object> params) {
        if (canConfirm && confirmed.contains(code)) {
            used.add(code);
            return;
        }
        Map<String, Object> all = new HashMap<>(params);
        all.put("canAcknowledge", canConfirm);
        throw new ApiException(422, code, all);
    }

    /** What was really asked and confirmed, for the audit log. Null when nothing was. */
    public Set<String> used() {
        return used.isEmpty() ? null : used;
    }
}
