package app.jewel.signin.internal;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Mobile;
import app.jewel.shared.tenant.PlainTx;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Makes the first platform administrator from a setting. Once there is one, the setting has no effect. */
@Component
class AdminBootstrap implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(AdminBootstrap.class);
    private static final String SETTING = "jewel.platform-admin-mobile";
    private static final long LOCK = 0x4A4557414DL;

    private final PlainTx plainTx;
    private final String setting;

    AdminBootstrap(PlainTx plainTx, @Value("${" + SETTING + "}") String setting) {
        this.plainTx = plainTx;
        this.setting = setting;
    }

    @Override
    public void run(ApplicationArguments args) {
        String mobile = setting.isBlank() ? null : mobile();
        plainTx.run(c -> {
            c.sql("select pg_advisory_xact_lock(:k)").param("k", LOCK).query().singleRow();
            if (c.sql("select exists (select 1 from app_user where is_platform_admin)").query(Boolean.class).single()) {
                return null;
            }
            if (mobile == null) {
                LOG.warn("There is no platform administrator. Set {} and start again.", SETTING);
                return null;
            }
            c.sql("""
                    insert into app_user (mobile, is_platform_admin) values (:m, true)
                    on conflict (mobile) do update set is_platform_admin = true
                    """).param("m", mobile).update();
            LOG.info("The first platform administrator was created");
            return null;
        });
    }

    private String mobile() {
        try {
            return Mobile.normalise(setting);
        } catch (ApiException e) {
            throw new IllegalStateException(SETTING + " is not an Indian mobile number");
        }
    }
}
