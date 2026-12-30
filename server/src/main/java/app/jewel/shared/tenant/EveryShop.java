package app.jewel.shared.tenant;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** For daily tasks: does the same work for each shop, one after the other. */
@Component
public class EveryShop {

    private static final Logger LOG = LoggerFactory.getLogger(EveryShop.class);

    private final PlainTx plainTx;

    EveryShop(PlainTx plainTx) {
        this.plainTx = plainTx;
    }

    /** An error in one shop is logged and does not stop the others. {@code task} names the work in the log. */
    public void run(String task, Consumer<UUID> work) {
        List<UUID> shops = plainTx.run(c -> c.sql("select id from tenant order by id").query(UUID.class).list());
        for (UUID shop : shops) {
            try {
                work.accept(shop);
            } catch (RuntimeException e) {
                LOG.error("{} failed for shop {}", task, shop, e);
            }
        }
    }
}
