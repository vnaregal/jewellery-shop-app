package app.jewel.setup;

import app.jewel.setup.internal.TaxRuleStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;


/** GST percent for each part of a price, by date. Call it inside the shop's own transaction. */
@org.springframework.stereotype.Component
public class TaxRules {

    public enum WorkType { JEWELLERY, REPAIR }

    public enum Component { METAL, MAKING, STONE, HALLMARK, OTHER, LABOUR, PARTS }

    /** The parts of a price that have a rate of their own. METAL includes wastage. */
    public enum Part {
        JEWELLERY_METAL(WorkType.JEWELLERY, Component.METAL),
        JEWELLERY_MAKING(WorkType.JEWELLERY, Component.MAKING),
        JEWELLERY_STONE(WorkType.JEWELLERY, Component.STONE),
        JEWELLERY_HALLMARK(WorkType.JEWELLERY, Component.HALLMARK),
        JEWELLERY_OTHER(WorkType.JEWELLERY, Component.OTHER),
        REPAIR_LABOUR(WorkType.REPAIR, Component.LABOUR),
        REPAIR_METAL(WorkType.REPAIR, Component.METAL),
        REPAIR_PARTS(WorkType.REPAIR, Component.PARTS),
        REPAIR_OTHER(WorkType.REPAIR, Component.OTHER);

        private final WorkType workType;
        private final Component component;

        Part(WorkType workType, Component component) {
            this.workType = workType;
            this.component = component;
        }

        public WorkType workType() {
            return workType;
        }

        public Component component() {
            return component;
        }

        /** Null when that kind of work has no such part. */
        public static Part of(WorkType workType, Component component) {
            for (Part p : values()) {
                if (p.workType == workType && p.component == component) {
                    return p;
                }
            }
            return null;
        }
    }

    private final TaxRuleStore store;

    TaxRules(TaxRuleStore store) {
        this.store = store;
    }

    /** The rates on this day. A part the owner has not set is left out: it is not zero. */
    public Map<Part, BigDecimal> inForce(JdbcClient tx, LocalDate day) {
        Map<Part, BigDecimal> out = new EnumMap<>(Part.class);
        store.newestFirst(tx).stream().filter(r -> !r.effectiveFrom().isAfter(day))
                .forEach(r -> out.putIfAbsent(r.part(), r.gstRate()));
        return out;
    }
}
