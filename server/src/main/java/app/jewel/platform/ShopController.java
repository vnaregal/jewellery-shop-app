package app.jewel.platform;

import app.jewel.platform.internal.ShopStore;
import app.jewel.platform.internal.ShopStore.After;
import app.jewel.platform.internal.ShopStore.ShopRow;
import app.jewel.platform.internal.ShopStore.Status;
import app.jewel.setup.NewShop;
import app.jewel.setup.ShopSettings;
import app.jewel.shared.access.RequiresRole;
import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.idempotency.OncePerKey;
import app.jewel.shared.input.Cursor;
import app.jewel.shared.input.Fields;
import app.jewel.shared.input.Fields.Need;
import app.jewel.shared.input.GstNumber;
import app.jewel.shared.input.IndianStates;
import app.jewel.shared.input.Page;
import app.jewel.shared.input.Patterns;
import app.jewel.shared.input.RequestKey;
import app.jewel.shared.input.Text;
import app.jewel.shared.input.Warning;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.Principal;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/platform/shops")
class ShopController {

    private final PlainTx plainTx;
    private final ShopStore store;
    private final Shops shops;

    ShopController(PlainTx plainTx, ShopStore store, Shops shops) {
        this.plainTx = plainTx;
        this.store = store;
        this.shops = shops;
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @GetMapping
    Page<ShopRow> list(@RequestParam(required = false) Status status, @RequestParam(required = false) String text,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        int size = Cursor.limit(limit);
        String search = Text.search("text", text);
        After after = Cursor.read(cursor, 2, p -> new After(p.get(0), UUID.fromString(p.get(1))));
        return Page.of(plainTx.run(tx -> store.list(tx, status, search, after, size + 1)), size,
                s -> Cursor.write(s.name(), s.id().toString()));
    }

    record Created(@JsonUnwrapped ShopRow shop, List<Warning> warnings) {
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        UUID id = RequestKey.parse(key);
        Shops.Start start = read(Fields.of(body));
        String hash = HexFormat.of().formatHex(OncePerKey.hash(body));
        ShopRow shop = shops.create(id, hash, start, person.userId());
        return new Created(shop, ShopSettings.gstWarnings(start.details().gstin(), start.details().stateCode()));
    }

    /** Either the status with a reason, or a plan with its dates. */
    @RequiresRole(Role.PLATFORM_ADMIN)
    @PatchMapping("/{id}")
    ShopRow change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        int version = f.version();
        boolean plan = f.sent("planId") || f.sent("startsOn") || f.sent("endsOn");
        if (!plan) {
            Status status = f.choice("status", null, Status.class);
            String reason = reason(f);
            return shops.setStatus(id, version, status, reason, person.userId());
        }
        f.refuse("status");
        UUID planId = f.id("planId", null);
        LocalDate startsOn = f.date("startsOn", null);
        LocalDate endsOn = f.date("endsOn", null);
        checkOrder(f, startsOn, endsOn);
        f.check();
        return shops.recordPlan(id, version, planId, startsOn, endsOn, person.userId());
    }

    @RequiresRole(Role.PLATFORM_ADMIN)
    @PatchMapping("/{id}/owner")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeOwnerNumber(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        String mobile = f.mobile("mobile", null, Need.REQUIRED);
        UUID ownerId = f.sent("ownerId") ? f.id("ownerId", null) : null;
        shops.changeOwnerNumber(id, ownerId, mobile, reason(f), person.userId());
    }

    /** Reads the reason as the last field: other bad fields are reported first. */
    private static String reason(Fields f) {
        String reason = f.text("reason", null, 500, Need.OPTIONAL);
        f.check();
        if (reason == null) {
            throw new ApiException(422, "REASON_NEEDED");
        }
        return reason;
    }

    private static Shops.Start read(Fields f) {
        String name = f.text("name", null, 200, Need.REQUIRED);
        String address = f.address("address", null, 500, Need.REQUIRED);
        String stateCode = f.code("stateCode", null, IndianStates.CODE, Need.REQUIRED);
        String phone = f.matching("phone", null, Patterns.PHONE, Need.REQUIRED);
        String gstin = f.text("gstin", null, 40, Need.OPTIONAL);
        String ownerName = f.text("ownerName", null, 100, Need.REQUIRED);
        String ownerMobile = f.mobile("ownerMobile", null, Need.REQUIRED);
        UUID planId = f.id("planId", null);
        LocalDate startsOn = f.date("startsOn", null);
        LocalDate endsOn = f.date("endsOn", null);
        checkOrder(f, startsOn, endsOn);
        f.check();
        String number = gstin == null ? null : GstNumber.parse(gstin).value();
        return new Shops.Start(new NewShop.Details(name, address, stateCode, phone, number), ownerName, ownerMobile,
                planId, startsOn, endsOn);
    }

    private static void checkOrder(Fields f, LocalDate startsOn, LocalDate endsOn) {
        if (startsOn != null && endsOn != null && endsOn.isBefore(startsOn)) {
            f.invalid("endsOn");
        }
    }
}
