package app.jewel.signin.internal;

import java.util.Base64;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Keys for OTP and PIN hashes. New hashes use {@code current}; older keys stay in {@code values} until
 * nothing made with them is left.
 */
@ConfigurationProperties("jewel.keys")
public record SecretKeys(KeySet otp, KeySet pin) {

    private static final int MIN_BYTES = 32;

    public SecretKeys {
        check("jewel.keys.otp", otp);
        check("jewel.keys.pin", pin);
    }

    // Messages name the setting and never its value.
    private static void check(String setting, KeySet keys) {
        if (keys == null || keys.values() == null || !keys.values().containsKey(keys.current())) {
            throw new IllegalArgumentException(setting + " needs a current key number and that key in values");
        }
        keys.values().forEach((number, value) -> {
            if (number < 1 || number > 127) {
                throw new IllegalArgumentException(setting + " key numbers must be 1 to 127");
            }
            if (decode(value).length < MIN_BYTES) {
                throw new IllegalArgumentException(
                        setting + " key " + number + " must be at least " + MIN_BYTES + " bytes in base64");
            }
        });
    }

    private static byte[] decode(String value) {
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            return new byte[0]; // reported as too short, without the value
        }
    }

    public record KeySet(int current, Map<Integer, String> values) {

        /** Null when the key is no longer in the settings. */
        byte[] key(int number) {
            String value = values.get(number);
            return value == null ? null : decode(value);
        }

        @Override
        public String toString() {
            return "KeySet[current=" + current + "]";
        }
    }
}
