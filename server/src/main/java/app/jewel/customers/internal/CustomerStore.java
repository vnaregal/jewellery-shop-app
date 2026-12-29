package app.jewel.customers.internal;

import app.jewel.customers.Customers.Locked;
import app.jewel.shared.input.Text;
import app.jewel.shared.input.Warning.Match;
import app.jewel.shared.time.DbTime;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Component;

@Component
public class CustomerStore {

    /** {@code toString} leaves out personal details, so that they cannot reach a log by accident. */
    public record Customer(UUID id, String name, String mobile, String address, String deliveryAddress, String stateCode,
            String email, String pan, String gstin, Instant messageConsentAt, UUID mergedIntoId, boolean hidden, int version) {

        @JsonProperty
        public boolean messageConsent() {
            return messageConsentAt != null;
        }

        /** Neither merged nor hidden. */
        public boolean open() {
            return mergedIntoId == null && !hidden;
        }

        /**
         * This customer, with what is missing taken from another record of the same person. An address without its own state
         * would be wrong, so they come together. Consent was given for a number, so it comes with the number.
         */
        public Customer filledFrom(Customer other) {
            boolean takeAddress = address == null && (other.address != null || stateCode == null);
            boolean takeNumber = mobile == null && other.mobile != null;
            boolean sameNumber = mobile != null && mobile.equals(other.mobile);
            Instant consent = takeNumber || sameNumber && messageConsentAt == null ? other.messageConsentAt : messageConsentAt;
            return new Customer(id, name, takeNumber ? other.mobile : mobile, takeAddress ? other.address : address,
                    first(deliveryAddress, other.deliveryAddress), takeAddress ? other.stateCode : stateCode,
                    first(email, other.email), first(pan, other.pan), first(gstin, other.gstin), consent, mergedIntoId, hidden,
                    version);
        }

        private static String first(String own, String others) {
            return own == null ? others : own;
        }

        @Override
        public String toString() {
            return "Customer[" + id + "]";
        }
    }

    /** What a list shows. */
    public record Entry(UUID id, String name, String mobile, String address) {
        @Override
        public String toString() {
            return "Entry[" + id + "]";
        }
    }

    /** A list entry with its place in the list. */
    public record Placed(Entry entry, After place) {
    }

    public record After(Instant createdAt, UUID id) {
    }

    private static final String IN_USE = " and merged_into_id is null and hidden_at is null ";

    private final Clock clock;

    CustomerStore(Clock clock) {
        this.clock = clock;
    }

    public Optional<Customer> find(JdbcClient tx, UUID id) {
        return tx.sql("select * from customer where id = :id").param("id", id).query(CustomerStore::row).optional();
    }

    public void lock(JdbcClient tx, UUID id) {
        tx.sql("select id from customer where id = :id for no key update").param("id", id).query(UUID.class).single();
    }

    /** Neither merged nor hidden, and it stays so until the end of this transaction. Waits while somebody closes it. */
    public boolean stayOpen(JdbcClient tx, UUID id) {
        return tx.sql("select id from customer where id = :id" + IN_USE + "for key share").param("id", id).query(UUID.class)
                .optional().isPresent();
    }

    /** Also the records merged into these. Always in the same order, so that two calls never wait for each other. */
    public List<Locked> lockForClosing(JdbcClient tx, Collection<UUID> ids) {
        return tx.sql("""
                select id, version, merged_into_id is null and hidden_at is null as open from customer
                where id = any(:ids) or merged_into_id = any(:ids) order by id for update
                """).param("ids", ids.toArray(UUID[]::new))
                .query((r, n) -> new Locked(r.getObject("id", UUID.class), r.getInt("version"), r.getBoolean("open"))).list();
    }

    /** Older records that point to the closed one now point to the one in use. */
    public void closeInto(JdbcClient tx, UUID closed, UUID inUse) {
        tx.sql("update customer set merged_into_id = :inUse, version = version + 1 where id = :closed or merged_into_id = :closed")
                .param("inUse", inUse).param("closed", closed).update();
    }

    /** How many records were changed. */
    public int erase(JdbcClient tx, UUID id, String name, Instant at) {
        return tx.sql("""
                update customer set name = :name, mobile = null, address = null, delivery_address = null, state_code = null,
                    email = null, pan = null, gstin = null, message_consent_at = null, hidden_at = :at, version = version + 1
                where id = :id or merged_into_id = :id
                """).param("name", name).param("at", DbTime.of(at)).param("id", id).update();
    }

    public Map<UUID, String> names(JdbcClient tx, Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        tx.sql("select id, name from customer where id = any(:ids)").param("ids", ids.toArray(UUID[]::new))
                .query(r -> {
                    out.put(r.getObject("id", UUID.class), r.getString("name"));
                });
        return out;
    }

    public UUID add(JdbcClient tx, UUID tenantId, Customer c, UUID by) {
        return values(tx.sql("""
                insert into customer (tenant_id, name, mobile, address, delivery_address, state_code, email, pan, gstin,
                                      message_consent_at, created_by, created_at)
                values (:t, :name, :mobile, :address, :delivery, :state, :email, :pan, :gstin, :consent, :by, :now)
                returning id
                """), c).param("t", tenantId).param("by", by).param("now", DbTime.of(clock.instant()))
                .query(UUID.class).single();
    }

    /** False when somebody else changed it first. */
    public boolean change(JdbcClient tx, Customer c) {
        return values(tx.sql("""
                update customer set name = :name, mobile = :mobile, address = :address, delivery_address = :delivery,
                    state_code = :state, email = :email, pan = :pan, gstin = :gstin, message_consent_at = :consent,
                    version = version + 1
                where id = :id and version = :version
                """), c).param("id", c.id()).param("version", c.version()).update() == 1;
    }

    private static StatementSpec values(StatementSpec sql, Customer c) {
        return sql.param("name", c.name()).param("mobile", c.mobile()).param("address", c.address())
                .param("delivery", c.deliveryAddress()).param("state", c.stateCode()).param("email", c.email())
                .param("pan", c.pan()).param("gstin", c.gstin())
                .param("consent", c.messageConsentAt() == null ? null : DbTime.of(c.messageConsentAt()));
    }

    /** Other customers with this number, the first one added first. */
    public List<Match> sameMobile(JdbcClient tx, String mobile, UUID except, int most) {
        return tx.sql("select id, name from customer where mobile = :mobile and id <> :except" + IN_USE
                        + "order by created_at, id limit :most")
                .param("mobile", mobile).param("except", except).param("most", most)
                .query((r, n) -> new Match(r.getObject("id", UUID.class), r.getString("name"))).list();
    }

    /** Newest first. {@code name}, {@code digits} (part of the ten-digit number) and {@code after} may be null. */
    public List<Placed> search(JdbcClient tx, String name, String digits, After after, int count) {
        return tx.sql("""
                select id, name, mobile, address, created_at from customer
                where (cast(:name as text) is null or name ilike :name escape '\\')
                  and (cast(:digits as text) is null or substr(mobile, 4) like :digits)
                  and (cast(:id as uuid) is null
                       or (created_at, id) < (cast(:at as timestamptz), cast(:id as uuid)))
                """ + IN_USE + "order by created_at desc, id desc limit :count")
                .param("name", name == null ? null : Text.anywhere(name))
                .param("digits", digits == null ? null : Text.anywhere(digits))
                .param("at", after == null ? null : DbTime.of(after.createdAt()))
                .param("id", after == null ? null : after.id()).param("count", count)
                .query((r, n) -> {
                    UUID id = r.getObject("id", UUID.class);
                    return new Placed(new Entry(id, r.getString("name"), r.getString("mobile"), r.getString("address")),
                            new After(DbTime.read(r, "created_at"), id));
                }).list();
    }

    private static Customer row(ResultSet r, int n) throws SQLException {
        return new Customer(r.getObject("id", UUID.class), r.getString("name"), r.getString("mobile"),
                r.getString("address"), r.getString("delivery_address"), r.getString("state_code"), r.getString("email"),
                r.getString("pan"), r.getString("gstin"), DbTime.read(r, "message_consent_at"),
                r.getObject("merged_into_id", UUID.class), r.getObject("hidden_at") != null, r.getInt("version"));
    }
}
