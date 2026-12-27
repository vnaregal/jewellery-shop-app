package app.jewel.signin;

import app.jewel.shared.time.DbTime;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** People by mobile number, for the modules that give them a place in a shop. Runs inside the caller's transaction. */
@Component
public class People {

    private final Clock clock;

    People(Clock clock) {
        this.clock = clock;
    }

    /** The person with this number, as {@code Mobile.normalise} writes it. Adds them when they are new. */
    public UUID personFor(JdbcClient tx, String mobile) {
        tx.sql("insert into app_user (mobile, created_at) values (:m, :now) on conflict (mobile) do nothing")
                .param("m", mobile).param("now", DbTime.of(clock.instant())).update();
        return tx.sql("select id from app_user where mobile = :m").param("m", mobile).query(UUID.class).single();
    }

    public Map<UUID, String> mobiles(JdbcClient tx, Collection<UUID> userIds) {
        Map<UUID, String> out = new HashMap<>();
        if (!userIds.isEmpty()) {
            tx.sql("select id, mobile from app_user where id in (:ids)").param("ids", userIds)
                    .query((r, n) -> out.put(r.getObject("id", UUID.class), r.getString("mobile"))).list();
        }
        return out;
    }
}
