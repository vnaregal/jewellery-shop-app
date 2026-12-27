package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SecretsTest {

    static final String A = Base64.getEncoder().encodeToString(new byte[32]);
    static final String B = Base64.getEncoder().encodeToString("another key that is long enough!".getBytes());

    static SecretKeys keys(int current) {
        var set = new SecretKeys.KeySet(current, Map.of(1, A, 2, B));
        return new SecretKeys(set, set);
    }

    final Secrets secrets = new Secrets(keys(1));
    final UUID id = UUID.randomUUID();

    @Test
    void otpMatchesOnlyItsOwnRequest() {
        byte[] hash = secrets.otpHash(id, "012345");
        assertThat(secrets.otpMatches(hash, id, "012345")).isTrue();
        assertThat(secrets.otpMatches(hash, id, "012346")).isFalse();
        assertThat(secrets.otpMatches(hash, UUID.randomUUID(), "012345")).isFalse();
    }

    @Test
    void pinMatchesOnlyItsOwnPhone() {
        String hash = secrets.pinHash(id, "2580");
        assertThat(hash).contains("argon2id").startsWith("k1$").doesNotContain("2580");
        assertThat(secrets.pinMatches(hash, id, "2580")).isTrue();
        assertThat(secrets.pinMatches(hash, id, "2581")).isFalse();
        assertThat(secrets.pinMatches(hash, UUID.randomUUID(), "2580")).isFalse();
    }

    @Test
    void oldKeyStillMatchesAfterTheCurrentKeyChanges() {
        byte[] otp = secrets.otpHash(id, "012345");
        String pin = secrets.pinHash(id, "2580");
        Secrets later = new Secrets(keys(2));
        assertThat(later.otpMatches(otp, id, "012345")).isTrue();
        assertThat(later.pinMatches(pin, id, "2580")).isTrue();
        assertThat(later.otpHash(id, "012345")[0]).isEqualTo((byte) 2);
        assertThat(later.pinHash(id, "2580")).startsWith("k2$");
    }

    @Test
    void aHashWithARemovedKeyDoesNotMatch() {
        byte[] otp = new Secrets(keys(2)).otpHash(id, "012345");
        String pin = new Secrets(keys(2)).pinHash(id, "2580");
        var only1 = new SecretKeys.KeySet(1, Map.of(1, A));
        Secrets without = new Secrets(new SecretKeys(only1, only1));
        assertThat(without.otpMatches(otp, id, "012345")).isFalse();
        assertThat(without.pinMatches(pin, id, "2580")).isFalse();
    }

    @Test
    void missingOrShortKeyIsNamedButNotShown() {
        var good = new SecretKeys.KeySet(1, Map.of(1, A));
        String shortKey = Base64.getEncoder().encodeToString("too short".getBytes());
        assertThatThrownBy(() -> new SecretKeys(null, good)).hasMessageContaining("jewel.keys.otp");
        assertThatThrownBy(() -> new SecretKeys(good, null)).hasMessageContaining("jewel.keys.pin");
        assertThatThrownBy(() -> new SecretKeys(good, new SecretKeys.KeySet(2, Map.of(1, A))))
                .hasMessageContaining("jewel.keys.pin");
        assertThatThrownBy(() -> new SecretKeys(new SecretKeys.KeySet(1, Map.of(1, shortKey)), good))
                .hasMessageContaining("jewel.keys.otp").hasMessageNotContaining(shortKey);
        assertThatThrownBy(() -> new SecretKeys(new SecretKeys.KeySet(1, Map.of(1, "not base64 !!")), good))
                .hasMessageContaining("jewel.keys.otp").hasMessageNotContaining("not base64");
        assertThat(good.toString()).doesNotContain(A);
    }

    @Test
    void tokensAreLongAndNeverRepeat() {
        Set<String> seen = new HashSet<>();
        IntStream.range(0, 1000).forEach(i -> seen.add(secrets.newToken()));
        assertThat(seen).hasSize(1000).allMatch(t -> t.matches("[A-Za-z0-9_-]{43}"));
        assertThat(secrets.tokenHash("a")).hasSize(32).isNotEqualTo(secrets.tokenHash("b"));
    }

    @Test
    void newOtpKeepsLeadingZeros() {
        // One in ten starts with 0: 2,000 tries miss it with a chance of about 1 in 10^91.
        assertThat(IntStream.range(0, 2000).mapToObj(i -> secrets.newOtp()))
                .allMatch(o -> o.matches("[0-9]{6}")).anyMatch(o -> o.startsWith("0"));
    }
}
