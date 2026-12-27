package app.jewel.signin.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/**
 * Makes and checks everything secret in sign-in (LLD 4.3). An OTP and a PIN have too few values to be safe as a
 * plain hash, so both are mixed with a key that is not in the database.
 */
public final class Secrets {

    private static final Pattern PIN_HASH = Pattern.compile("k([0-9]{1,3})\\$(.+)");

    private final SecureRandom random = new SecureRandom();
    // 16-byte salt, 32-byte hash, 1 lane, 19 MiB, 2 passes.
    private final Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    private final SecretKeys keys;

    public Secrets(SecretKeys keys) {
        this.keys = keys;
    }

    /** One byte with the key number, then the HMAC. */
    public byte[] otpHash(UUID requestId, String otp) {
        int number = keys.otp().current();
        byte[] mac = hmac(keys.otp().key(number), requestId, otp);
        return ByteBuffer.allocate(1 + mac.length).put((byte) number).put(mac).array();
    }

    public boolean otpMatches(byte[] hash, UUID requestId, String otp) {
        byte[] key = keys.otp().key(hash[0]);
        return key != null
                && MessageDigest.isEqual(Arrays.copyOfRange(hash, 1, hash.length), hmac(key, requestId, otp));
    }

    /** {@code k<key number>$} and then the Argon2id text. */
    public String pinHash(UUID deviceId, String pin) {
        int number = keys.pin().current();
        return "k" + number + "$" + argon2.encode(mixed(keys.pin().key(number), deviceId, pin));
    }

    public boolean pinMatches(String hash, UUID deviceId, String pin) {
        Matcher m = PIN_HASH.matcher(hash);
        if (!m.matches()) {
            return false;
        }
        byte[] key = keys.pin().key(Integer.parseInt(m.group(1)));
        return key != null && argon2.matches(mixed(key, deviceId, pin), m.group(2));
    }

    /** For session tokens, setup tokens and phone keys. */
    public String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A token has 256 random bits, so a plain hash is enough. */
    public byte[] tokenHash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String newOtp() {
        return "%06d".formatted(random.nextInt(1_000_000));
    }

    private static String mixed(byte[] key, UUID deviceId, String pin) {
        return Base64.getEncoder().encodeToString(hmac(key, deviceId, pin));
    }

    private static byte[] hmac(byte[] key, UUID owner, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(ByteBuffer.allocate(16).putLong(owner.getMostSignificantBits())
                    .putLong(owner.getLeastSignificantBits()).array());
            return mac.doFinal(secret.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
