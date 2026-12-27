package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import app.jewel.testsupport.HttpTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The way out of a blocked shop: sign out, remove the phone, or go to another shop. */
class BlockedShopTest extends HttpTest {

    private UUID inA;
    private UUID inB;
    private Phone phone;

    @BeforeEach
    void insideAShopThatIsThenBlocked() {
        String mobile = newMobile();
        UUID user = fx.user(mobile);
        UUID shopA = fx.tenant();
        inA = fx.memberFor(shopA, user, "OWNER");
        inB = fx.memberFor(fx.tenant(), user, "STAFF");
        phone = signIn(mobile, "2580");
        assertThat(choose(inA).status()).isEqualTo(200);
        db.sql("update tenant set status = 'BLOCKED' where id = :id").param("id", shopA).update();
    }

    private Response choose(UUID membership) {
        return call("POST", "/api/v1/auth/select-shop", phone.token(), Map.of("membershipId", membership));
    }

    private Response logout(boolean removePhone) {
        return call("POST", "/api/v1/auth/logout", phone.token(), Map.of("removePhone", removePhone));
    }

    @Test
    void nothingElseWorks() {
        refused(me(phone.token()), 403, "SHOP_BLOCKED");
        refused(call("POST", "/api/v1/auth/refresh", phone.token(), null), 403, "SHOP_BLOCKED");
        refused(choose(inA), 403, "SHOP_BLOCKED");
    }

    @Test
    void switchToAnotherShop() {
        assertThat(choose(inB).status()).isEqualTo(200);
        assertThat(me(phone.token()).json().path("role").asString("")).isEqualTo("STAFF");
    }

    @Test
    void signOut() {
        assertThat(logout(false).status()).isEqualTo(204);
        refused(me(phone.token()), 401, "SESSION_ENDED");
        assertThat(enterPin(phone.phoneKey(), "2580").status()).isEqualTo(200);
    }

    @Test
    void removeThePhone() {
        assertThat(logout(true).status()).isEqualTo(204);
        refused(enterPin(phone.phoneKey(), "2580"), 401, "OTP_NEEDED");
    }

    @Test
    void deactivatedPersonStillRefused() {
        db.sql("update membership set active = false where id = :id").param("id", inA).update();
        refused(choose(inB), 401, "SESSION_ENDED");
        refused(logout(true), 401, "SESSION_ENDED");
    }
}
