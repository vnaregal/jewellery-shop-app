package app.jewel.signin;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.internal.Mobile;
import app.jewel.signin.internal.OtpRequests;
import app.jewel.signin.internal.OtpRequests.Try;
import app.jewel.signin.internal.PeopleReader;
import app.jewel.signin.internal.PeopleReader.Person;
import app.jewel.signin.internal.Secrets;
import app.jewel.signin.internal.ShopAccess;
import app.jewel.signin.internal.SignInLog;
import app.jewel.signin.internal.SignInLog.Event;
import app.jewel.signin.internal.SmsDispatch;
import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Signing in and staying signed in (LLD 4). Each method runs its own transactions. */
@Service
public class SignIn {

    private final PlainTx plainTx;
    private final PeopleReader people;
    private final OtpRequests otps;
    private final Secrets secrets;
    private final SmsDispatch sms;
    private final SignInLog log;

    SignIn(PlainTx plainTx, PeopleReader people, OtpRequests otps, Secrets secrets, SmsDispatch sms, SignInLog log) {
        this.plainTx = plainTx;
        this.people = people;
        this.otps = otps;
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
}
