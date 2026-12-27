package app.jewel.signin.internal;

import app.jewel.signin.SmsSender;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** For a developer's own computer only: shows the OTP on the console instead of sending it. */
@Component
@Profile("dev")
class DevSmsSender implements SmsSender {

    @Override
    public void sendOtp(String mobile, String otp) {
        System.out.println("DEV SMS to " + mobile + ": " + otp);
    }
}
