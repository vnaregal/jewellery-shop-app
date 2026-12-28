package app.jewel.platform.internal;

import app.jewel.shared.tenant.TenantTx;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The only way the administrator's calls reach the inside of a shop. A test lists who may use it (LLD 3.2). */
@Component
public class ForShop {

    private final TenantTx tenantTx;

    ForShop(TenantTx tenantTx) {
        this.tenantTx = tenantTx;
    }

    public <T> T runForShop(UUID tenantId, Function<JdbcClient, T> work) {
        return tenantTx.run(tenantId, work);
    }
}
