package vn.sunvibe.auth.core.infrastructure.persistence.adapter.user;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.IdCardKeyRotationRepository;
import vn.sunvibe.auth.core.domain.repository.user.IdCardRewriteBatch;
import vn.sunvibe.shared.crypto.CryptoService;
import vn.sunvibe.shared.crypto.UnreadableCiphertextException;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link IdCardKeyRotationRepository} in SQL: the entity decrypts its number when it is read, so one account with a lost
 * key would stop the whole batch, and it has no business with {@code last_update}. The number in clear stays in here.
 */
@Component
@RequiredArgsConstructor
public class IdCardKeyRotationRepositoryAdapter implements IdCardKeyRotationRepository {

    /** Bound to the prefixes of the active encryption key and the active index key, in this order. */
    private static final String UNDER_OTHER_KEYS = "id_card_number is not null and (not starts_with(id_card_number, ?)"
            + " or id_card_number_hash is null or not starts_with(id_card_number_hash, ?))";

    private static final String NEXT = "select id, id_card_number from users where " + UNDER_OTHER_KEYS
            + " and id > ? order by id limit ?";

    private static final String COUNT = "select count(*) from users where " + UNDER_OTHER_KEYS;

    /**
     * Writes only over the value that was read, and only when the row is free: a sign-in that holds it is not waited for,
     * and a number changed meanwhile is not overwritten. The lock is the one of a security command, which a foreign key
     * insert into refresh_tokens does not wait for.
     */
    private static final String REWRITE = "update users set id_card_number = ?, id_card_number_hash = ? where id ="
            + " (select id from users where id = ? and id_card_number = ? for no key update skip locked)";

    /**
     * The live account that has the number of a live account under the active index key. Asked before the write: a write
     * that the unique index refuses makes PostgreSQL put the hash into its own log, again in every pass.
     */
    private static final String HOLDER = "select other.id from users mine join users other on other.id_card_number_hash = ?"
            + " and other.deleted_at is null and other.id <> mine.id where mine.id = ? and mine.deleted_at is null";

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;

    @Override
    public IdCardRewriteBatch rewriteAfter(UserId after, int limit) {
        List<StoredNumber> batch = jdbc.query(NEXT,
                (row, index) -> new StoredNumber(row.getString("id"), row.getString("id_card_number")),
                crypto.ciphertextPrefix(), crypto.blindIndexPrefix(), after == null ? "" : after.getValue(), limit);
        int rewritten = 0;
        int skipped = 0;
        List<IdCardRewriteBatch.Duplicate> duplicates = new ArrayList<>();
        List<UserId> unreadable = new ArrayList<>();
        for (StoredNumber stored : batch) {
            try {
                String number = crypto.decrypt(stored.value());
                String hash = crypto.blindIndex(number);
                List<String> holder = jdbc.queryForList(HOLDER, String.class, hash, stored.id());
                if (!holder.isEmpty()) {
                    duplicates.add(new IdCardRewriteBatch.Duplicate(UserId.from(stored.id()), UserId.from(holder.getFirst())));
                    continue;
                }
                int rows = jdbc.update(REWRITE, crypto.encrypt(number), hash, stored.id(), stored.value());
                rewritten += rows;
                skipped += 1 - rows;
            } catch (UnreadableCiphertextException e) {
                unreadable.add(UserId.from(stored.id()));
            } catch (DuplicateKeyException e) {
                // Only idx_users_id_card_number_hash can refuse it: somebody took the number since the look-up above, and
                // the next pass names both accounts
                skipped++;
            }
        }
        UserId last = batch.size() < limit ? null : UserId.from(batch.getLast().id());
        return new IdCardRewriteBatch(rewritten, skipped, duplicates, unreadable, last);
    }

    @Override
    public long countUnderOtherKeys() {
        Long count = jdbc.queryForObject(COUNT, Long.class, crypto.ciphertextPrefix(), crypto.blindIndexPrefix());
        return count == null ? 0 : count;
    }

    private record StoredNumber(String id, String value) {
    }
}
