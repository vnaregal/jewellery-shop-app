package app.jewel.customers;

import app.jewel.customers.internal.CustomerStore;
import app.jewel.customers.internal.CustomerStore.After;
import app.jewel.customers.internal.CustomerStore.Customer;
import app.jewel.customers.internal.CustomerStore.Entry;
import app.jewel.customers.internal.CustomerStore.Placed;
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
import app.jewel.shared.input.Warning.Match;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.signin.Principal;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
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
@RequestMapping("/api/v1/customers")
class CustomerController {

    private static final int MATCHES_SHOWN = 5;
    private static final Pattern PART_OF_A_NUMBER = Pattern.compile("[0-9 +-]*[0-9][0-9 +-]*");

    private final TenantTx tenantTx;
    private final CustomerStore store;
    private final ShopSettings settings;
    private final OncePerKey once;
    private final Clock clock;

    CustomerController(TenantTx tenantTx, CustomerStore store, ShopSettings settings, OncePerKey once, Clock clock) {
        this.tenantTx = tenantTx;
        this.store = store;
        this.settings = settings;
        this.once = once;
        this.clock = clock;
    }

    record CustomerAnswer(@JsonUnwrapped Customer customer, List<Warning> warnings) {
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping
    Page<Entry> list(@RequestParam(required = false) String text, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor, @AuthenticationPrincipal Principal person) {
        int size = Cursor.limit(limit);
        After after = Cursor.read(cursor, 2, p -> new After(Instant.parse(p.get(0)), UUID.fromString(p.get(1))));
        String typed = Text.search("text", text);
        boolean number = typed != null && PART_OF_A_NUMBER.matcher(typed).matches();
        List<Placed> rows = tenantTx.run(person.tenantId(), tx -> store.search(tx, number ? null : typed,
                number ? withoutPrefix(typed) : null, after, size + 1));
        Page<Placed> page = Page.of(rows, size,
                r -> Cursor.write(r.place().createdAt().toString(), r.place().id().toString()));
        return new Page<>(page.items().stream().map(Placed::entry).toList(), page.nextCursor());
    }

    /** The digits to look for inside a ten-digit number: 098765, +91 98765 and 98765 all mean the same. */
    private static String withoutPrefix(String typed) {
        String digits = typed.replaceAll("[^0-9]", "");
        if (typed.startsWith("+91") || digits.length() == 12 && digits.startsWith("91")) {
            return digits.substring(2);
        }
        return digits.length() > 1 && digits.startsWith("0") ? digits.substring(1) : digits;
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @GetMapping("/{id}")
    CustomerAnswer read(@PathVariable UUID id, @AuthenticationPrincipal Principal person) {
        return tenantTx.run(person.tenantId(), tx -> new CustomerAnswer(find(tx, id), List.of()));
    }

    /** The app may send this twice on a weak connection, so it needs a key. */
    @RequiresRole({Role.OWNER, Role.STAFF})
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    String add(@RequestHeader(name = RequestKey.HEADER, required = false) String key, @RequestBody JsonNode body,
            @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        Customer wanted = read(f, new Customer(null, null, null, null, null, null, null, null, null, null, 0));
        f.check();
        Customer checked = withGstin(wanted);
        return tenantTx.run(person.tenantId(), tx -> once.run(tx, person.tenantId(), person.membershipId(), key,
                "POST /customers", body, () -> {
                    UUID id = store.add(tx, person.tenantId(), checked, person.membershipId());
                    return answer(tx, find(tx, id), true, true);
                }));
    }

    @RequiresRole({Role.OWNER, Role.STAFF})
    @PatchMapping("/{id}")
    CustomerAnswer change(@PathVariable UUID id, @RequestBody JsonNode body, @AuthenticationPrincipal Principal person) {
        Fields f = Fields.of(body);
        return tenantTx.run(person.tenantId(), tx -> {
            Customer now = find(tx, id);
            Customer wanted = read(f, now);
            int version = f.version();
            f.check();
            Customer next = withGstin(wanted);
            if (version != now.version() || !next.equals(now) && !store.change(tx, next)) {
                throw ApiException.versionChanged();
            }
            boolean numberChanged = next.mobile() != null && !next.mobile().equals(now.mobile());
            return answer(tx, find(tx, id), numberChanged, f.sent("gstin") || f.sent("stateCode"));
        });
    }

    private Customer find(JdbcClient tx, UUID id) {
        return store.find(tx, id).orElseThrow(ApiException::notFound);
    }

    private Customer read(Fields f, Customer now) {
        String name = f.text("name", now.name(), 200, Need.REQUIRED);
        String mobile = f.mobile("mobile", now.mobile(), Need.OPTIONAL);
        String address = f.address("address", now.address(), 500, Need.OPTIONAL);
        String delivery = f.address("deliveryAddress", now.deliveryAddress(), 500, Need.OPTIONAL);
        String stateCode = f.code("stateCode", now.stateCode(), IndianStates.CODE, Need.OPTIONAL);
        String email = f.matching("email", now.email(), Patterns.EMAIL, Need.OPTIONAL);
        String pan = f.code("pan", now.pan(), Patterns.PAN, Need.OPTIONAL);
        String gstin = f.text("gstin", now.gstin(), 40, Need.OPTIONAL);
        Boolean consent = f.flag("messageConsent", now.messageConsent());
        Instant consentAt = consent == null || !consent ? null
                : now.messageConsentAt() == null ? clock.instant() : now.messageConsentAt();
        return new Customer(now.id(), name, mobile, address, delivery, stateCode, email, pan, gstin, consentAt,
                now.version());
    }

    private static Customer withGstin(Customer c) {
        String gstin = c.gstin() == null ? null : GstNumber.parse(c.gstin()).value();
        return new Customer(c.id(), c.name(), c.mobile(), c.address(), c.deliveryAddress(), c.stateCode(), c.email(),
                c.pan(), gstin, c.messageConsentAt(), c.version());
    }

    private CustomerAnswer answer(JdbcClient tx, Customer c, boolean checkMobile, boolean checkGstin) {
        List<Warning> warnings = new ArrayList<>();
        if (checkMobile && c.mobile() != null) {
            List<Match> same = store.sameMobile(tx, c.mobile(), c.id(), MATCHES_SHOWN);
            if (!same.isEmpty()) {
                warnings.add(new Warning("MOBILE_EXISTS", "mobile", same));
            }
        }
        if (checkGstin) {
            String state = c.stateCode() == null ? settings.stateCode(tx) : c.stateCode();
            warnings.addAll(ShopSettings.gstWarnings(c.gstin(), state));
        }
        return new CustomerAnswer(c, warnings);
    }
}
