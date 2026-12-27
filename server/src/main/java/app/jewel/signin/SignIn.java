package app.jewel.signin;

import app.jewel.shared.access.Role;
import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.internal.Devices;
import app.jewel.signin.internal.Mobile;
import app.jewel.signin.internal.OtpRequests;
import app.jewel.signin.internal.OtpRequests.Proof;
import app.jewel.signin.internal.OtpRequests.Try;
import app.jewel.signin.internal.PeopleReader;
import app.jewel.signin.internal.PeopleReader.Person;
import app.jewel.signin.internal.PinRules;
import app.jewel.signin.internal.Secrets;
import app.jewel.signin.internal.Sessions;
import app.jewel.signin.internal.Sessions.Live;
import app.jewel.signin.internal.ShopAccess;
import app.jewel.signin.internal.SignInLog;
import app.jewel.signin.internal.SignInLog.Event;
import app.jewel.signin.internal.SmsDispatch;
import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Signing in and staying signed in (LLD 4). Each method runs its own transactions. */
@Service
public class SignIn {

    private final PlainTx plainTx;
    private final PeopleReader people;
    private final OtpRequests otps;
    private final Devices devices;
    private final Sessions sessions;
    private final Secrets secrets;
    private final SmsDispatch sms;
    private final SignInLog log;

    SignIn(PlainTx plainTx, PeopleReader people, OtpRequests otps, Devices devices, Sessions sessions, Secrets secrets,
            SmsDispatch sms, SignInLog log) {
        this.plainTx = plainTx;
        this.people = people;
        this.otps = otps;
        this.devices = devices;
        this.sessions = sessions;
        this.secrets = secrets;
        this.sms = sms;
        this.log = log;
    }

    /** Does the same work and gives the same answer for every number, so it does not show who is registered. */
    public OtpRequested requestOtp(String mobile, String installId, InetAddress ip) {
        String number = Mobile.normalise(mobile);
        Optional<Person> person = people.findByMobile(number);
        List<ShopAccess> shops = people.shopsOf(person.map(Person::id).orElseGet(UUID::randomUUID));
        boolean send = person.isPresent()
                && (person.get().platformAdmin() || shops.stream().anyMatch(ShopAccess::usable));
        UUID requestId = UUID.randomUUID();
        String otp = secrets.newOtp();
        byte[] hash = secrets.otpHash(requestId, otp);
        plainTx.run(c -> {
            otps.checkLimits(c, number, installId, ip);
            otps.save(c, requestId, number, person.map(Person::id).orElse(null), send ? hash : null, installId, ip);
            log.write(c, Event.OTP_REQUESTED, person.map(Person::id).orElse(null), null, null, ip);
            return null;
        });
        if (send) {
            sms.send(requestId, number, otp);
        }
        return new OtpRequested(requestId, (int) OtpRequests.WAIT.toSeconds());
    }

    /** Returns a setup token: it works once, for 10 minutes, to set the first PIN on a phone. */
    public String verifyOtp(UUID requestId, String otp, InetAddress ip) {
        // The try is counted and saved before comparing, so many guesses at one moment cannot pass the limit.
        Optional<Try> counted = plainTx.run(c -> {
            Optional<Try> t = otps.countTry(c, requestId);
            if (t.isEmpty()) {
                log.write(c, Event.OTP_EXPIRED, null, null, null, ip);
            }
            return t;
        });
        Try entry = counted.orElseThrow(() -> new ApiException(401, "OTP_EXPIRED"));
        // A number that got no SMS has no hash. Compare all the same, so the time taken does not show it.
        byte[] hash = entry.otpHash() == null ? secrets.otpHash(UUID.randomUUID(), otp) : entry.otpHash();
        if (!secrets.otpMatches(hash, requestId, otp)) {
            plainTx.run(c -> {
                log.write(c, Event.OTP_WRONG, entry.userId(), null, null, ip);
                return null;
            });
            throw new ApiException(401, "OTP_WRONG");
        }
        String setupToken = secrets.newToken();
        boolean first = plainTx.run(c -> {
            boolean marked = otps.markUsed(c, requestId, secrets.tokenHash(setupToken));
            log.write(c, marked ? Event.OTP_RIGHT : Event.OTP_EXPIRED, entry.userId(), null, null, ip);
            return marked;
        });
        if (!first) {
            throw new ApiException(401, "OTP_EXPIRED");
        }
        return setupToken;
    }

    /** Saves the PIN for this phone and signs in. The phone key in the answer is never shown again. */
    public Opened setFirstPin(String setupToken, String pin, String platform, String model, InetAddress ip) {
        if (PinRules.isEasy(pin)) {
            throw new ApiException(400, "PIN_TOO_EASY");
        }
        String phoneKey = secrets.newToken();
        UUID deviceId = UUID.randomUUID();
        NewSession session = plainTx.run(c -> {
            Proof proof = otps.useSetupToken(c, secrets.tokenHash(setupToken))
                    .orElseThrow(() -> new ApiException(401, "OTP_EXPIRED"));
            devices.add(c, deviceId, proof.userId(), secrets.tokenHash(phoneKey), secrets.pinHash(deviceId, pin),
                    proof.otpAt(), platform, model);
            log.write(c, Event.PIN_SET, proof.userId(), null, deviceId, ip);
            return open(c, proof.userId(), deviceId, proof.otpAt());
        });
        return choices(session, phoneKey);
    }

    /** Opens the app on a phone that has a PIN. */
    public Opened verifyPin(String phoneKey, String pin, InetAddress ip) {
        Devices.Try entry = comparePin(c -> devices.countTry(c, secrets.tokenHash(phoneKey)), pin, ip);
        NewSession session = plainTx.run(c -> {
            if (!devices.resetTries(c, entry.deviceId())) {
                throw new ApiException(401, "OTP_NEEDED");
            }
            log.write(c, Event.PIN_RIGHT, entry.userId(), null, entry.deviceId(), ip);
            return open(c, entry.userId(), entry.deviceId(), entry.otpAt());
        });
        return choices(session, null);
    }

    public void changePin(Principal p, String currentPin, String newPin, InetAddress ip) {
        if (PinRules.isEasy(newPin)) {
            throw new ApiException(400, "PIN_TOO_EASY");
        }
        Devices.Try entry = comparePin(c -> devices.countTry(c, p.deviceId()), currentPin, ip);
        String hash = secrets.pinHash(p.deviceId(), newPin);
        plainTx.run(c -> {
            if (!devices.resetTries(c, entry.deviceId())) {
                throw new ApiException(401, "OTP_NEEDED");
            }
            devices.changePin(c, entry.deviceId(), hash);
            log.write(c, Event.PIN_CHANGED, entry.userId(), p.tenantId(), entry.deviceId(), ip);
            return null;
        });
    }

    /** Returns only for the right PIN. The try is saved before comparing, so guesses at one moment all count. */
    private Devices.Try comparePin(Function<JdbcClient, Optional<Devices.Try>> count, String pin, InetAddress ip) {
        Devices.Try entry = plainTx.run(count).orElseThrow(() -> new ApiException(401, "OTP_NEEDED"));
        if (secrets.pinMatches(entry.pinHash(), entry.deviceId(), pin)) {
            return entry;
        }
        boolean locked = entry.triesLeft() == 0;
        plainTx.run(c -> {
            if (locked) {
                devices.revoke(c, entry.deviceId());
            }
            log.write(c, locked ? Event.PIN_LOCKED : Event.PIN_WRONG, entry.userId(), null, entry.deviceId(), ip);
            return null;
        });
        throw locked ? new ApiException(401, "PIN_LOCKED")
                : new ApiException(401, "PIN_WRONG", Map.of("triesLeft", entry.triesLeft()));
    }

    private record NewSession(UUID id, String token, UUID userId, Instant otpAt) {
    }

    private NewSession open(JdbcClient c, UUID userId, UUID deviceId, Instant otpAt) {
        NewSession s = new NewSession(UUID.randomUUID(), secrets.newToken(), userId, otpAt);
        sessions.add(c, s.id(), deviceId, secrets.tokenHash(s.token()));
        return s;
    }

    /** What this person may open. When that is exactly one thing, it is opened. */
    private Opened choices(NewSession session, String phoneKey) {
        List<ShopAccess> shops = people.shopsOf(session.userId()).stream()
                .filter(s -> s.openTo(session.otpAt())).toList();
        boolean admin = people.isPlatformAdmin(session.userId());
        List<ShopAccess> usable = shops.stream().filter(ShopAccess::usable).toList();
        UUID chosen = null;
        if (admin && usable.isEmpty()) {
            plainTx.run(c -> {
                sessions.choosePlatform(c, session.id());
                return null;
            });
        } else if (!admin && usable.size() == 1) {
            ShopAccess only = usable.getFirst();
            chosen = only.membershipId();
            plainTx.run(c -> {
                sessions.chooseShop(c, session.id(), only);
                return null;
            });
        }
        List<ShopChoice> offered = shops.stream()
                .map(s -> new ShopChoice(s.membershipId(), s.shopName(), s.role(), s.blocked())).toList();
        return new Opened(phoneKey, session.token(), offered, admin, chosen);
    }

    /** The check on every request (LLD 4.4). Reads the membership anew, so a change counts from the next request. */
    public Principal resolve(String token) {
        Live s = plainTx.run(c -> sessions.find(c, secrets.tokenHash(token))).orElseThrow(SignIn::sessionEnded);
        if (s.asPlatformAdmin()) {
            if (!s.platformAdmin()) {
                throw sessionEnded();
            }
            return new Principal(s.id(), s.deviceId(), s.userId(), null, null, Role.PLATFORM_ADMIN);
        }
        if (s.membershipId() == null) {
            return new Principal(s.id(), s.deviceId(), s.userId(), null, null, null);
        }
        ShopAccess shop = people.shopsOf(s.userId()).stream()
                .filter(m -> m.membershipId().equals(s.membershipId()) && m.openTo(s.otpAt()))
                .findFirst().orElseThrow(SignIn::sessionEnded);
        if (shop.blocked()) {
            throw new ApiException(403, "SHOP_BLOCKED");
        }
        return new Principal(s.id(), s.deviceId(), s.userId(), shop.tenantId(), shop.membershipId(), shop.role());
    }

    private static ApiException sessionEnded() {
        return new ApiException(401, "SESSION_ENDED");
    }

    public Me me(Principal p) {
        if (p.membershipId() == null) {
            return new Me(null, p.role(), null, List.of(), null);
        }
        ShopAccess shop = people.shopsOf(p.userId()).stream()
                .filter(m -> m.membershipId().equals(p.membershipId())).findFirst().orElseThrow(SignIn::sessionEnded);
        return new Me(shop.name(), shop.role(), new Me.Shop(shop.tenantId(), shop.shopName()), List.of(), shop.planEndsOn());
    }
}
