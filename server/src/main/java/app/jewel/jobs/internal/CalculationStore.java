package app.jewel.jobs.internal;

import app.jewel.jobs.Price;
import app.jewel.jobs.PriceInput;
import app.jewel.jobs.Stone;
import app.jewel.pricing.ItemResult;
import app.jewel.pricing.TaxGroup;
import app.jewel.shared.time.DbTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@Component
public class CalculationStore {

    /** Raise it when the rules in {@code Pricing} change, so that old prices can still be explained. */
    private static final int ENGINE = 1;

    private final JsonMapper json;

    CalculationStore(JsonMapper json) {
        this.json = json;
    }

    public UUID add(JdbcClient tx, UUID tenantId, UUID jobId, String purpose, Price p, UUID by, Instant at) {
        PriceInput in = p.input();
        ItemResult r = p.result();
        UUID id = tx.sql("""
                insert into price_calculation (tenant_id, job_id, purpose, engine_version, rate_id, rate, gross_weight,
                    stone_weight, other_weight, net_weight, wastage_type, wastage_value, wastage_weight, making_rate,
                    min_making, metal_value, wastage_amount, making_charge, stone_value, hallmark_charge, other_charge,
                    discount_type, discount_input, discount, subtotal, tax_groups, cgst, sgst, total, change_reason,
                    created_by, created_at)
                values (:t, :job, :purpose, :engine, :rateId, :rate, :gross, :stoneWeight, :otherWeight, :net,
                    :wastageType, :wastageValue, :wastageWeight, :makingRate, :minMaking, :metal, :wastageAmount,
                    :making, :stoneValue, :hallmark, :other, :discountType, :discountInput, :discount, :subtotal,
                    cast(:taxGroups as jsonb), :cgst, :sgst, :total, :reason, :by, :at)
                returning id
                """).param("t", tenantId).param("job", jobId).param("purpose", purpose).param("engine", ENGINE)
                .param("rateId", p.rateId()).param("rate", p.rate()).param("gross", in.gross())
                .param("stoneWeight", in.stoneWeight()).param("otherWeight", in.otherWeight()).param("net", r.netWeight())
                .param("wastageType", in.wastageType()).param("wastageValue", in.wastageValue())
                .param("wastageWeight", r.wastageWeight()).param("makingRate", in.makingRate())
                .param("minMaking", in.minMaking()).param("metal", r.metalValue()).param("wastageAmount", r.wastageValue())
                .param("making", r.makingCharge()).param("stoneValue", in.stoneValue()).param("hallmark", in.hallmark())
                .param("other", in.other()).param("discountType", in.discountType())
                .param("discountInput", in.discountValue()).param("discount", r.discount()).param("subtotal", r.subtotal())
                .param("taxGroups", write(r.taxGroups())).param("cgst", r.cgst()).param("sgst", r.sgst())
                .param("total", r.total()).param("reason", p.changeReason()).param("by", by).param("at", DbTime.of(at))
                .query(UUID.class).single();
        int line = 0;
        for (Stone s : in.stones()) {
            tx.sql("""
                    insert into stone_line (tenant_id, calculation_id, line_no, name, pieces, weight, weight_unit, value)
                    values (:t, :calculation, :line, :name, :pieces, :weight, :unit, :value)
                    """).param("t", tenantId).param("calculation", id).param("line", ++line).param("name", s.name())
                    .param("pieces", s.pieces()).param("weight", s.weight()).param("unit", s.weightUnit())
                    .param("value", s.value()).update();
        }
        return id;
    }

    public Map<UUID, Price> find(JdbcClient tx, Collection<UUID> ids) {
        UUID[] wanted = ids.toArray(UUID[]::new);
        Map<UUID, List<Stone>> stones = new HashMap<>();
        tx.sql("select * from stone_line where calculation_id = any(:ids) order by calculation_id, line_no")
                .param("ids", wanted).query(r -> {
                    stones.computeIfAbsent(r.getObject("calculation_id", UUID.class), k -> new ArrayList<>())
                            .add(new Stone(r.getString("name"), r.getObject("pieces", Integer.class),
                                    r.getBigDecimal("weight"), r.getString("weight_unit"), r.getBigDecimal("value")));
                });
        Map<UUID, Price> out = new HashMap<>();
        tx.sql("select * from price_calculation where id = any(:ids)").param("ids", wanted).query(r -> {
            UUID id = r.getObject("id", UUID.class);
            out.put(id, row(r, id, stones.getOrDefault(id, List.of())));
        });
        return out;
    }

    private Price row(ResultSet r, UUID id, List<Stone> stones) throws SQLException {
        PriceInput in = new PriceInput(r.getBigDecimal("gross_weight"), r.getBigDecimal("stone_weight"),
                r.getBigDecimal("other_weight"), r.getString("wastage_type"), r.getBigDecimal("wastage_value"),
                r.getBigDecimal("making_rate"), r.getBigDecimal("min_making"), r.getBigDecimal("stone_value"),
                List.copyOf(stones), r.getBigDecimal("hallmark_charge"), r.getBigDecimal("other_charge"),
                r.getString("discount_type"), r.getBigDecimal("discount_input"));
        BigDecimal net = r.getBigDecimal("net_weight");
        BigDecimal wastage = r.getBigDecimal("wastage_weight");
        // Not a column: the minimum was used when the rate per gram came to less (LLD 6.1 step 5).
        boolean minimumUsed = net.add(wastage).multiply(in.makingRate()).setScale(2, RoundingMode.HALF_UP)
                .compareTo(in.minMaking()) < 0;
        ItemResult result = new ItemResult(net, wastage, r.getBigDecimal("metal_value"), r.getBigDecimal("wastage_amount"),
                r.getBigDecimal("making_charge"), minimumUsed, in.stoneValue(), r.getBigDecimal("discount"),
                r.getBigDecimal("subtotal"), read(r.getString("tax_groups")), r.getBigDecimal("cgst"),
                r.getBigDecimal("sgst"), r.getBigDecimal("total"));
        return new Price(id, r.getObject("rate_id", UUID.class), r.getBigDecimal("rate"), in, result,
                r.getString("change_reason"));
    }

    private String write(List<TaxGroup> groups) {
        ArrayNode out = json.createArrayNode();
        for (TaxGroup g : groups) {
            out.addObject().put("rate", g.rate().setScale(2).toPlainString()).put("taxable", g.taxable().toPlainString())
                    .put("cgst", g.cgst().toPlainString()).put("sgst", g.sgst().toPlainString());
        }
        return out.toString();
    }

    private List<TaxGroup> read(String groups) {
        List<TaxGroup> out = new ArrayList<>();
        for (JsonNode g : json.readTree(groups)) {
            out.add(new TaxGroup(number(g, "rate").stripTrailingZeros(), number(g, "taxable"), number(g, "cgst"),
                    number(g, "sgst")));
        }
        return List.copyOf(out);
    }

    private static BigDecimal number(JsonNode group, String name) {
        return new BigDecimal(group.path(name).stringValue());
    }
}
