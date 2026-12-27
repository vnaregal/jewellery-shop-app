package app.jewel.shared.config;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.shared.tenant.TenantTx;
import app.jewel.shared.tenant.UserTx;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DatabaseConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TenantTx tenantTx(DataSource dataSource) {
        return new TenantTx(dataSource);
    }

    @Bean
    UserTx userTx(DataSource dataSource) {
        return new UserTx(dataSource);
    }

    @Bean
    PlainTx plainTx(DataSource dataSource) {
        return new PlainTx(dataSource);
    }
}
