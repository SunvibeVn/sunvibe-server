package vn.sunvibe.auth.core.infrastructure.persistence.adapter.user;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.vo.*;
import vn.sunvibe.auth.core.domain.repository.user.LockedUser;
import vn.sunvibe.auth.core.infrastructure.persistence.mapper.auto.UserMapperImpl;
import vn.sunvibe.auth.core.infrastructure.persistence.mapper.auto.UserVOMapperImpl;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import vn.sunvibe.shared.crypto.AesGcmCryptoService;
import vn.sunvibe.shared.crypto.CryptoService;

import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * An account whose ID card number is stored under a retired key (SV-223): it reads as before, its number still counts as
 * taken, and the next save of the account moves it to the active keys.
 */
@DataJpaTest
@Import({AesGcmCryptoService.class, UserRepositoryAdapter.class, UserMapperImpl.class, UserVOMapperImpl.class})
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
class UserRepositoryAdapterRetiredKeyTest {

    private static final String ACCOUNT = "01ARZ3NDEKTSV4RRFFQ69G5FAV";
    private static final IdCardNumber NUMBER = IdCardNumber.create("123456789012");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("app.crypto.id-card-key", () -> bytesOf(3));
        registry.add("app.crypto.id-card-index-key", () -> bytesOf(4));
        registry.add("app.crypto.id-card-retired-keys", () -> bytesOf(1));
        registry.add("app.crypto.id-card-retired-index-keys", () -> bytesOf(2));
    }

    @Autowired
    private UserRepositoryAdapter users;

    @Autowired
    private CryptoService active;

    @Autowired
    private EntityManager entityManager;

    private final CryptoService before = new AesGcmCryptoService(bytesOf(1), bytesOf(2), "", "");

    private static String bytesOf(int value) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) value);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @BeforeEach
    void storeTheAccountUnderTheRetiredKeys() {
        users.create(AuthTestUsers.withPhone(UserId.create(ACCOUNT), "Nguyen Van A", "0912345678",
                Email.create("a@example.com"), Password.create("hashed-password"), ProfileImage.create(null), null,
                new HashSet<>(), Instant.now()));
        store(before.encrypt(NUMBER.getValue()), before.blindIndex(NUMBER.getValue()));
    }

    @Test
    void findById_numberUnderARetiredKey_readsIt() {
        assertEquals(NUMBER, users.findById(UserId.from(ACCOUNT)).orElseThrow().getIdCardNumber());
    }

    @Test
    void existsByIdCardNumber_hashOfARetiredKey_true() {
        assertTrue(users.existsByIdCardNumber(NUMBER));
        assertFalse(users.existsByIdCardNumber(IdCardNumber.create("987654321098")));
    }

    /** The hash as it was stored before it named its key. */
    @Test
    void existsByIdCardNumber_untaggedHashOfARetiredKey_true() {
        store(before.encrypt(NUMBER.getValue()), before.blindIndexForms(NUMBER.getValue()).getLast());

        assertTrue(users.existsByIdCardNumber(NUMBER));
    }

    @Test
    void save_accountUnderRetiredKeys_movesBothColumnsToTheActiveKeys() {
        AppUser account = users.findById(UserId.from(ACCOUNT)).orElseThrow();

        users.save(new LockedUser(account));

        entityManager.clear();
        Object[] row = (Object[]) entityManager
                .createNativeQuery("SELECT id_card_number, id_card_number_hash FROM users WHERE id = :id")
                .setParameter("id", ACCOUNT)
                .getSingleResult();
        assertTrue(((String) row[0]).startsWith(active.ciphertextPrefix()), "the number stayed under the retired key");
        assertEquals(NUMBER.getValue(), active.decrypt((String) row[0]));
        assertEquals(active.blindIndex(NUMBER.getValue()), row[1]);
    }

    private void store(String number, String hash) {
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE users SET id_card_number = :number, id_card_number_hash = :hash WHERE id = :id")
                .setParameter("number", number)
                .setParameter("hash", hash)
                .setParameter("id", ACCOUNT)
                .executeUpdate();
        entityManager.clear();
    }
}
