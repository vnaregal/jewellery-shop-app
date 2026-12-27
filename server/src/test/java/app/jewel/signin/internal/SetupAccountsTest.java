package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.testsupport.HttpTest;
import app.jewel.testsupport.TestDb;
import app.jewel.testsupport.TestSettings;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SetupAccountsTest extends HttpTest {

    private UUID reviewer;

    @BeforeEach
    void cleanAccounts() {
        db.sql("update app_user set is_platform_admin = false").update();
        reviewer = db.sql("select id from app_user where mobile = :m").param("m", TestSettings.REVIEW_MOBILE)
                .query(UUID.class).optional().orElseGet(() -> fx.user(TestSettings.REVIEW_MOBILE));
        // Earlier tests' shops now belong to somebody else.
        db.sql("update membership set app_user_id = :other where app_user_id = :u")
                .param("other", fx.user()).param("u", reviewer).update();
    }

    private void startWith(String setting) {
        new AdminBootstrap(new PlainTx(TestDb.get().app()), setting).run(null);
    }

    private List<String> administrators() {
        return db.sql("select mobile from app_user where is_platform_admin").query(String.class).list();
    }

    @Test
    void createsAdministratorOnce() {
        String first = newMobile();
        startWith(first.substring(3));
        startWith(first);
        startWith(newMobile());
        assertThat(administrators()).containsExactly(first);
    }

    @Test
    void twoServersStartingTogetherCreateOne() {
        atOnce(2, () -> {
            startWith(newMobile());
            return null;
        });
        assertThat(administrators()).hasSize(1);
    }

    @Test
    void anExistingPersonBecomesTheAdministrator() {
        String mobile = newMobile();
        fx.user(mobile);
        startWith(mobile);
        assertThat(administrators()).containsExactly(mobile);
    }

    @Test
    void noSettingNoAdministrator(CapturedOutput output) {
        startWith("");
        assertThat(administrators()).isEmpty();
        assertThat(output.getOut()).contains("WARN").contains("jewel.platform-admin-mobile");
    }

    @Test
    void anUnusableSettingIsNamedButNotShown() {
        assertThatThrownBy(() -> startWith("12345")).hasMessageContaining("jewel.platform-admin-mobile")
                .hasMessageNotContaining("12345");
    }

    private void reviewerIn(boolean demo) {
        UUID shop = fx.tenant();
        db.sql("update tenant set is_demo = :d where id = :id").param("d", demo).param("id", shop).update();
        fx.memberFor(shop, reviewer, "OWNER");
    }

    private Response enterReviewCode() {
        Response asked = askOtp(TestSettings.REVIEW_MOBILE);
        assertThat(asked.status()).isEqualTo(200);
        return verifyOtp(asked.json().path("requestId").asString(""), TestSettings.REVIEW_CODE);
    }

    @Test
    void reviewCodeWorksForDemoShop() throws Exception {
        int before = sms.count(TestSettings.REVIEW_MOBILE);
        reviewerIn(true);
        assertThat(enterReviewCode().status()).isEqualTo(200);
        Thread.sleep(300);
        assertThat(sms.count(TestSettings.REVIEW_MOBILE)).isEqualTo(before);
    }

    @Test
    void reviewCodeRefusedWhenOneShopIsReal() {
        reviewerIn(true);
        reviewerIn(false);
        Response r = enterReviewCode();
        assertThat(r.code()).isEqualTo("OTP_WRONG");
        assertThat(sms.nextOtp(TestSettings.REVIEW_MOBILE)).as("a normal OTP was sent").hasSize(6);
    }

    @Test
    void reviewCodeRefusedForTheAdministrator() {
        reviewerIn(true);
        db.sql("update app_user set is_platform_admin = true where id = :u").param("u", reviewer).update();
        assertThat(enterReviewCode().code()).isEqualTo("OTP_WRONG");
        sms.nextOtp(TestSettings.REVIEW_MOBILE);
    }

    @Test
    void reviewCodeRefusedWithoutAShop() {
        assertThat(enterReviewCode().code()).isEqualTo("OTP_WRONG");
    }

    @Test
    void reviewSettings() {
        assertThat(new ReviewAccount("", "").code(TestSettings.REVIEW_MOBILE, false, List.of())).isEmpty();
        assertThatThrownBy(() -> new ReviewAccount(TestSettings.REVIEW_MOBILE, "")).hasMessageContaining("jewel.review");
        assertThatThrownBy(() -> new ReviewAccount(TestSettings.REVIEW_MOBILE, "12ab")).hasMessageContaining("jewel.review")
                .hasMessageNotContaining("12ab");
    }
}
