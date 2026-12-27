package app.jewel.signin;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.internal.Mobile;
import app.jewel.signin.internal.OtpRequests;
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
}
