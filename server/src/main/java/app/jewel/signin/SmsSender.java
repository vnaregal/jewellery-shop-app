package app.jewel.signin;

/** Sends an OTP by SMS. May be slow and may throw: the person's request never waits for it. */
public interface SmsSender {

    /** {@code mobile} is {@code +91} and ten digits. Must stop when its thread is interrupted. */
    void sendOtp(String mobile, String otp);
}
