package vn.sunvibe.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.auth.core.application.service.user.IdCardKeyRotationService;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationResult;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.vo.Email;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.IdCardRewriteBatch;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.auth.core.infrastructure.persistence.adapter.user.IdCardKeyRotationRepositoryAdapter;
import vn.sunvibe.shared.crypto.AesGcmCryptoService;
import vn.sunvibe.shared.crypto.CryptoService;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

/**
 * An ID card key rotation on PostgreSQL (SV-223): rows of the keys before, moved to the keys after. The keys are 32 equal
 * bytes, the numbers are made up. The test profile's own keys play no part.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import({ PostgresContainerConfig.class, CapturingMessagesConfig.class })
class IdCardKeyRotationPostgresTest {

	private static final Path USAGE = Path.of("..", "scripts", "ops", "id-card-key-usage.sql");
	private static final String FIRST = "001000000001";
	private static final String SECOND = "001000000002";
	private static final String THIRD = "001000000003";

	private final CryptoService before = new AesGcmCryptoService(bytesOf(1), bytesOf(2), "", "");
	private final CryptoService during = new AesGcmCryptoService(bytesOf(3), bytesOf(4), bytesOf(1), bytesOf(2));
	private final CryptoService after = new AesGcmCryptoService(bytesOf(3), bytesOf(4), "", "");

	@Autowired
	private UserDomainRepository users;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transaction;

	@Autowired
	private PostgresContainerConfig.PostgresTestDatabase database;

	private static String bytesOf(int value) {
		byte[] bytes = new byte[32];
		Arrays.fill(bytes, (byte) value);
		return Base64.getEncoder().encodeToString(bytes);
	}

	/** The database is shared with other tests of this context, whose rows are under other keys. */
	@BeforeEach
	@AfterEach
	void noNumberStored() {
		jdbc.update("update users set id_card_number = null, id_card_number_hash = null");
	}

	@Test
	void rotation_rowsOfTheOldKeys_readAndFoundUnderTheNewKeysAlone() {
		String live = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		String untagged = account(untagged(before.encrypt(SECOND)), before.blindIndexForms(SECOND).getLast());
		String deleted = account(before.encrypt(THIRD), before.blindIndex(THIRD));
		jdbc.update("update users set deleted_at = last_update where id = ?", deleted);
		String withoutNumber = account(null, null);
		Object lastUpdate = column(live, "last_update");

		IdCardKeyRotationResult result = rotate(during);

		assertEquals(3, result.rewritten());
		assertEquals(0, result.remaining());
		assertUnderTheNewKeys(live, FIRST);
		assertUnderTheNewKeys(untagged, SECOND);
		assertUnderTheNewKeys(deleted, THIRD);
		assertEquals(null, column(withoutNumber, "id_card_number"));
		assertEquals(lastUpdate, column(live, "last_update"), "a rotation is no change of the account");
	}

	@Test
	void rotation_ranBefore_writesNothing() {
		String account = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		rotate(during);
		Object stored = column(account, "id_card_number");

		IdCardKeyRotationResult again = rotate(during);

		assertEquals(0, again.rewritten());
		assertEquals(stored, column(account, "id_card_number"));
	}

	/** A stop between two rows leaves each row whole under one pair of keys; a new process finishes the rest. */
	@Test
	void rotation_stoppedAfterABatch_anotherProcessFinishes() {
		// In the order of the rotation: ids made in one millisecond do not have to ascend
		List<String> accounts = Stream.generate(() -> account(null, null)).limit(3).sorted().toList();
		store(accounts.get(0), before.encrypt(FIRST), before.blindIndex(FIRST));
		store(accounts.get(1), before.encrypt(SECOND), before.blindIndex(SECOND));
		store(accounts.get(2), before.encrypt(THIRD), before.blindIndex(THIRD));
		IdCardKeyRotationRepositoryAdapter stopped = new IdCardKeyRotationRepositoryAdapter(jdbc, during);

		IdCardRewriteBatch batch = stopped.rewriteAfter(null, 2);

		assertEquals(2, batch.rewritten());
		assertEquals(accounts.get(1), batch.last().getValue());
		assertEquals(1, stopped.countUnderOtherKeys());
		assertEquals(FIRST, during.decrypt((String) column(accounts.get(0), "id_card_number")));
		assertEquals(THIRD, during.decrypt((String) column(accounts.get(2), "id_card_number")));

		assertEquals(1, rotate(during).rewritten());
		assertUnderTheNewKeys(accounts.get(2), THIRD);
	}

	@Test
	void rotation_rowLockedByASignIn_skippedWithoutWaiting() throws Exception {
		String locked = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		String free = account(before.encrypt(SECOND), before.blindIndex(SECOND));

		IdCardKeyRotationResult result = transaction.execute(status -> {
			jdbc.queryForList("select id from users where id = ? for no key update", locked);
			try {
				return CompletableFuture.supplyAsync(() -> rotate(during)).get(60, TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IllegalStateException("the rotation waited for the lock", e);
			}
		});

		assertEquals(1, result.skipped());
		assertEquals(1, result.remaining());
		assertUnderTheNewKeys(free, SECOND);
		assertEquals(1, rotate(during).rewritten());
		assertUnderTheNewKeys(locked, FIRST);
	}

	/** The number changes after the rotation read it and before it writes. */
	@Test
	void rotation_numberChangedMeanwhile_keepsTheNewNumber() {
		String account = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		CryptoService changesTheRowFirst = new Delegating(during) {
			@Override
			public String encrypt(String plaintext) {
				store(account, during.encrypt(SECOND), during.blindIndex(SECOND));
				return super.encrypt(plaintext);
			}
		};

		IdCardKeyRotationResult result = rotate(changesTheRowFirst);

		assertEquals(0, result.rewritten());
		assertEquals(1, result.skipped());
		assertUnderTheNewKeys(account, SECOND);
	}

	/**
	 * Two live rows with one number, each under another index key: no unique index saw them, the rotation does. It must
	 * not find out by a refused write: PostgreSQL logs the refused hash.
	 */
	@Test
	void rotation_twoLiveRowsWithOneNumber_leavesTheOldOneAndGoesOn() {
		String old = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		String holder = account(after.encrypt(FIRST), after.blindIndex(FIRST));
		String other = account(before.encrypt(SECOND), before.blindIndex(SECOND));
		Object stored = column(old, "id_card_number");

		IdCardKeyRotationResult result = rotate(during);

		assertEquals(List.of(new IdCardKeyRotationResult.Duplicate(old, holder)), result.duplicates());
		assertEquals(1, result.remaining());
		assertEquals(stored, column(old, "id_card_number"));
		assertUnderTheNewKeys(other, SECOND);
		assertFalse(database.container().getLogs().contains(after.blindIndex(FIRST)), "the log of PostgreSQL holds the hash");
	}

	/** Somebody signs up with the number after the rotation looked for a holder and before it writes. */
	@Test
	void rotation_numberTakenMeanwhile_skipsTheRowAndTheNextPassNamesBoth() {
		String old = account(before.encrypt(THIRD), before.blindIndex(THIRD));
		String holder = account(null, null);
		CryptoService signsUpFirst = new Delegating(during) {
			@Override
			public String encrypt(String plaintext) {
				store(holder, during.encrypt(THIRD), during.blindIndex(THIRD));
				return super.encrypt(plaintext);
			}
		};

		IdCardKeyRotationResult result = rotate(signsUpFirst);

		assertEquals(1, result.skipped());
		assertEquals(1, result.remaining());
		assertEquals(List.of(new IdCardKeyRotationResult.Duplicate(old, holder)), rotate(during).duplicates());
	}

	/** The number of a deleted account is free again, so a live account may hold it too, under either key. */
	@Test
	void rotation_deletedRowWithTheNumberOfALiveOne_isNoDuplicate() {
		String deletedOld = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		String deletedNew = account(after.encrypt(SECOND), after.blindIndex(SECOND));
		jdbc.update("update users set deleted_at = last_update where id in (?, ?)", deletedOld, deletedNew);
		String liveNew = account(after.encrypt(FIRST), after.blindIndex(FIRST));
		String liveOld = account(before.encrypt(SECOND), before.blindIndex(SECOND));

		IdCardKeyRotationResult result = rotate(during);

		assertEquals(2, result.rewritten());
		assertEquals(0, result.remaining());
		assertUnderTheNewKeys(deletedOld, FIRST);
		assertUnderTheNewKeys(liveNew, FIRST);
		assertUnderTheNewKeys(liveOld, SECOND);
	}

	@Test
	void rotation_rowOfALostKey_leavesItUntouchedAndGoesOn() {
		CryptoService lost = new AesGcmCryptoService(bytesOf(7), bytesOf(8), "", "");
		String unreadable = account(lost.encrypt(FIRST), lost.blindIndex(FIRST));
		String other = account(before.encrypt(SECOND), before.blindIndex(SECOND));
		Object stored = column(unreadable, "id_card_number");

		IdCardKeyRotationResult result = rotate(during);

		assertEquals(List.of(unreadable), result.unreadable());
		assertEquals(1, result.remaining());
		assertEquals(stored, column(unreadable, "id_card_number"));
		assertUnderTheNewKeys(other, SECOND);
	}

	/** The hash comes from the number, so a lost index key costs nothing once the rotation ran. */
	@Test
	void rotation_onlyTheIndexKeyIsLost_buildsTheHashAgain() {
		CryptoService nextIndexKey = new AesGcmCryptoService(bytesOf(1), bytesOf(4), "", "");
		String oldHash = account(before.encrypt(FIRST), before.blindIndex(FIRST));
		String noHash = account(before.encrypt(SECOND), null);

		IdCardKeyRotationResult result = rotate(nextIndexKey);

		assertEquals(2, result.rewritten());
		assertEquals(0, result.remaining());
		assertEquals(nextIndexKey.blindIndex(FIRST), column(oldHash, "id_card_number_hash"));
		assertEquals(nextIndexKey.blindIndex(SECOND), column(noHash, "id_card_number_hash"));
		assertTrue(FIRST.equals(nextIndexKey.decrypt((String) column(oldHash, "id_card_number"))), "another number is stored");
	}

	@Test
	void usageScript_rowsOfSeveralKeys_countsThemByKeyAndShowsNoValue() throws Exception {
		account(before.encrypt(FIRST), before.blindIndex(FIRST));
		account(untagged(before.encrypt(SECOND)), before.blindIndexForms(SECOND).getLast());
		String deleted = account(after.encrypt(THIRD), after.blindIndex(THIRD));
		jdbc.update("update users set deleted_at = last_update where id = ?", deleted);

		ExecResult usage = psql(USAGE);

		assertEquals(0, usage.getExitCode(), usage.getStderr());
		assertEquals(Set.of(
				"encryption|" + keyId(before.ciphertextPrefix()) + "|1|0",
				"encryption|untagged|1|0",
				"encryption|" + keyId(after.ciphertextPrefix()) + "|0|1",
				"index|" + keyId(before.blindIndexPrefix()) + "|1|0",
				"index|untagged|1|0",
				"index|" + keyId(after.blindIndexPrefix()) + "|0|1"),
				Set.copyOf(usage.getStdout().lines().filter(line -> !line.isBlank()).toList()));
	}

	private IdCardKeyRotationResult rotate(CryptoService crypto) {
		IdCardKeyRotationResult result =
				new IdCardKeyRotationService(new IdCardKeyRotationRepositoryAdapter(jdbc, crypto)).execute();
		assertTrue(result.passEnded(), "a few rows are one batch");
		return result;
	}

	private void assertUnderTheNewKeys(String account, String number) {
		String stored = (String) column(account, "id_card_number");
		// Not assertEquals on the number: a failure would print it
		assertTrue(number.equals(after.decrypt(stored)), "another number is stored");
		assertEquals(after.blindIndex(number), column(account, "id_card_number_hash"));
		assertTrue(stored.startsWith(after.ciphertextPrefix()));
		assertFalse(stored.contains(number));
	}

	private String account(String number, String hash) {
		String id = ulidGenerator.generateId();
		users.create(AppUser.registerWithEmail(UserId.create(id), "Card holder",
				Email.create(id.toLowerCase() + "@example.com"), Password.create("hash"), new HashSet<>(Set.of("TENANT")),
				AppClock.currentUTC()));
		store(id, number, hash);
		return id;
	}

	private void store(String account, String number, String hash) {
		jdbc.update("update users set id_card_number = ?, id_card_number_hash = ? where id = ?", number, hash, account);
	}

	private Object column(String account, String name) {
		Map<String, Object> row = jdbc.queryForMap(
				"select id_card_number, id_card_number_hash, last_update from users where id = ?", account);
		return row.get(name);
	}

	/** The form of before values named their key. */
	private static String untagged(String stored) {
		return stored.substring(stored.lastIndexOf('.') + 1);
	}

	private static String keyId(String prefix) {
		return prefix.substring("v1.".length(), prefix.length() - 1);
	}

	private ExecResult psql(Path script) throws Exception {
		assertTrue(Files.isRegularFile(script), "script missing: " + script.toAbsolutePath().normalize());
		String inContainer = "/tmp/" + script.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(script), inContainer);
		return database.container().execInContainer("psql", "-U", database.container().getUsername(), "-d",
				database.name(), "-f", inContainer);
	}

	private static class Delegating implements CryptoService {

		private final CryptoService target;

		Delegating(CryptoService target) {
			this.target = target;
		}

		@Override
		public String encrypt(String plaintext) {
			return target.encrypt(plaintext);
		}

		@Override
		public String decrypt(String ciphertext) {
			return target.decrypt(ciphertext);
		}

		@Override
		public String blindIndex(String value) {
			return target.blindIndex(value);
		}

		@Override
		public List<String> blindIndexForms(String value) {
			return target.blindIndexForms(value);
		}

		@Override
		public String ciphertextPrefix() {
			return target.ciphertextPrefix();
		}

		@Override
		public String blindIndexPrefix() {
			return target.blindIndexPrefix();
		}
	}
}
