package app.jewel.setup;

import app.jewel.audit.Audit;
import app.jewel.setup.TaxRules.Part;
import app.jewel.setup.internal.Settings;
import app.jewel.setup.internal.Settings.LimitAction;
import app.jewel.setup.internal.SettingsStore;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.GstNumber;
import app.jewel.shared.input.IndianStates;
import app.jewel.shared.input.Patterns;
import app.jewel.shared.input.Warning;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.time.ShopDay;
import app.jewel.signin.Principal;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/settings")
class SettingsController {

    private static final Pattern PREFIX = Pattern.compile("[A-Z0-9]{1,3}");
    private static final Pattern SAC = Pattern.compile("[0-9]{4}|[0-9]{6}");
    private static final Pattern UPI = Pattern.compile("[A-Za-z0-9._-]{2,80}@[A-Za-z0-9.-]{2,40}");

    private final TenantTx tenantTx;
    private final SettingsStore store;
    private final TaxRules taxRules;
    private final ShopDay days;
    private final Audit audit;

    SettingsController(TenantTx tenantTx, SettingsStore store, TaxRules taxRules, ShopDay days, Audit audit) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.taxRules = taxRules;
        this.days = days;
        this.audit = audit;
    }

    record SettingsAnswer(@JsonUnwrapped Settings settings, List<String> setupMissing, List<Warning> warnings) {
    }

    @RequiresRole(Role.OWNER)
    @GetMapping
    SettingsAnswer read(@AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> answer(tx, person, List.of()));
    }

    @RequiresRole(Role.OWNER)
    @PatchMapping
    SettingsAnswer change(@RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            Settings now = store.read(tx).orElseThrow(ApiException::notFound);
            Settings next = read(f, now);
            if (next.version() != now.version()) {
                throw ApiException.versionChanged();
            }
            if (!next.equals(now)) {
                if (!store.change(tx, next)) {
                    throw ApiException.versionChanged();
                }
                audit.record(tx, person.tenantId(), person.membershipId(), "SETTINGS_CHANGED", "shop_settings",
                        person.tenantId(), now, next, null);
            }
            boolean gstTouched = f.sent("gstin") || f.sent("stateCode");
            return answer(tx, person, gstTouched ? ShopSettings.gstWarnings(next.gstin(), next.stateCode()) : List.of());
        });
    }

    private SettingsAnswer answer(JdbcClient tx, Principal person, List<Warning> warnings) {
        Settings s = store.read(tx).orElseThrow(ApiException::notFound);
        boolean gstRatesSet = taxRules.inForce(tx, days.today(tx, person.tenantId())).size() == Part.values().length;
        return new SettingsAnswer(s, store.missing(tx, s, gstRatesSet), warnings);
    }

    private static Settings read(Fields f, Settings now) {
        f.refuse("lateSaleDays");
        String gstin = f.text("gstin", now.gstin(), 40, Need.OPTIONAL);
        String pan = f.code("pan", now.pan(), Patterns.PAN, Need.OPTIONAL);
        String legalName = f.text("legalName", now.legalName(), 200, Need.REQUIRED);
        String address = f.address("address", now.address(), 500, Need.REQUIRED);
        String stateCode = f.code("stateCode", now.stateCode(), IndianStates.CODE, Need.REQUIRED);
        String phone = f.matching("phone", now.phone(), Patterns.PHONE, Need.REQUIRED);
        String email = f.matching("email", now.email(), Patterns.EMAIL, Need.OPTIONAL);
        String upiId = f.matching("upiId", now.upiId(), UPI, Need.OPTIONAL);
        List<String> terms = f.lines("billTerms", now.billTerms(), 5, 200);
        String prefix = f.code("billPrefix", now.billPrefix(), PREFIX, Need.REQUIRED);
        Integer dueDays = f.integer("dueDays", now.dueDays(), 0, 365);
        Integer cancelDays = f.integer("invoiceCancelDays", now.invoiceCancelDays(), 0, 365);
        String sac = f.matching("repairSac", now.repairSac(), SAC, Need.OPTIONAL);
        var discount = f.decimal("staffDiscountLimit", now.staffDiscountLimit(), 12, 2, Need.REQUIRED);
        Boolean rates = f.flag("staffCanEnterRates", now.staffCanEnterRates());
        Boolean reports = f.flag("staffCanViewReports", now.staffCanViewReports());
        Boolean charges = f.flag("staffCanChangeCharges", now.staffCanChangeCharges());
        var cashLimit = f.decimal("cashLimit", now.cashLimit(), 12, 2, Need.REQUIRED);
        LimitAction action = f.choice("cashLimitAction", now.cashLimitAction(), LimitAction.class);
        var panLimit = f.decimal("panLimit", now.panLimit(), 12, 2, Need.REQUIRED);
        int version = f.version();
        f.check();
        String number = gstin == null ? null : GstNumber.parse(gstin).value();
        return new Settings(legalName, address, stateCode, phone, email, number,
                panFor(now, number, pan, f.sent("pan")), upiId, terms, prefix, dueDays, cancelDays, sac, discount, rates,
                reports, charges, cashLimit, action, panLimit, version);
    }

    /**
     * A PAN the owner typed stays. One that came from the GST number follows it (FR-SHP-10), also when an app sends the
     * old PAN along untouched with a new GST number.
     */
    private static String panFor(Settings now, String gstin, String pan, boolean typed) {
        String fromNumber = gstin == null ? null : new GstNumber(gstin).pan();
        boolean cameFromOld = now.gstin() != null && Objects.equals(now.pan(), new GstNumber(now.gstin()).pan());
        boolean untouched = !typed || gstin != null && Objects.equals(pan, now.pan());
        return pan == null || cameFromOld && untouched ? fromNumber : pan;
    }
}
