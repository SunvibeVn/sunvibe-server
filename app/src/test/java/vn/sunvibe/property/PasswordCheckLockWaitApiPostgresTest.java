package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * How long the password check of the landlord's confirmation, of the withdrawal and of the confirmation of an agreement
 * waits for the account's row (SV-472), and that such a wait leaves the count of wrong passwords alone: over HTTP, the row
 * held on another connection, with three seconds for each wait and seven for the whole. Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s" })
@ExtendWith(OutputCaptureExtension.class)
class PasswordCheckLockWaitApiPostgresTest extends AgreementStopApiTestBase {

	/** What a writer of the count takes. */
	private static final String ACCOUNT = "select id from users where id = ? for no key update";
	/** What the insert of a row that refers to the account takes, such as a session's. */
	private static final String REFERENCE = "select id from users where id = ? for key share";
	private static final String WRONG = "Not-The-Password-1";
	/** A command without a limit ends then, so that a red run shows how long it waited. */
	private static final long LET_GO_MILLIS = 12_000;

	/** The three commands that ask for the password. */
	private enum Command {
		CONFIRMATION,
		WITHDRAWAL,
		AGREEMENT_CONFIRMATION
	}

	/** The call of a command with one password or another. */
	private interface Call {

		Result with(String password) throws Exception;
	}

	private record Prepared(TestUser owner, Call call) {
	}

	private final ScheduledExecutorService releases = Executors.newScheduledThreadPool(3);

	@Override
	String phonePrefix() {
		return "0827";
	}

	@AfterAll
	void stopReleases() {
		releases.shutdownNow();
	}

	/** The right password gets the answer of a wrong one, or the answer alone would tell them apart without a count. */
	@ParameterizedTest
	@CsvSource({
			"CONFIRMATION, true, 0", "CONFIRMATION, true, 2", "CONFIRMATION, false, 2",
			"WITHDRAWAL, true, 0", "WITHDRAWAL, true, 2", "WITHDRAWAL, false, 2",
			"AGREEMENT_CONFIRMATION, true, 0", "AGREEMENT_CONFIRMATION, true, 2", "AGREEMENT_CONFIRMATION, false, 4" })
	void check_accountHeldByAnotherTransaction_isToldSo_whateverThePassword_andCountsNothing(Command command, boolean right,
			int wrongBefore, CapturedOutput output) throws Exception {
		Prepared prepared = prepared(command);
		TestUser owner = prepared.owner();
		String password = right ? passwordOf(owner) : WRONG;
		wrongBefore(owner, wrongBefore);
		String before = storedRows(owner);
		int logged = output.getAll().length();

		try (Hold held = new Hold(ACCOUNT, owner.userId())) {
			ScheduledFuture<?> letGo = releaseAfter(held);
			long start = System.nanoTime();
			Result refused = prepared.call().with(password);
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();
			letGo.cancel(false);

			assertCode(503, "CHANGE_IN_PROGRESS", refused);
			assertEquals("2", refused.header("Retry-After"));
			assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
					refused.body().path("message").asString());
			assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
			// The lower bound only shows that the wait was real; the database measures the limit with its own clock
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(before, storedRows(owner));
		}
		assertOneWarning(output.getAll().substring(logged), List.of(owner.userId(), password));

		Result again = prepared.call().with(password);
		if (right) {
			assertEquals(204, again.status(), again.rawBody());
			assertEquals(0, wrongPasswords(owner));
		} else {
			assertEquals(wrongBefore == 4 ? 423 : 400, again.status(), again.rawBody());
			assertEquals(wrongBefore + 1, wrongPasswords(owner), "only this one counted");
		}
	}

	/** A wait that ends well counts as if nobody had been in the way. */
	@ParameterizedTest
	@EnumSource
	void check_accountFreeInTime_countsTheWrongPassword_andTheFifthLocks(Command command) throws Exception {
		Prepared prepared = prepared(command);
		TestUser owner = prepared.owner();
		wrongBefore(owner, 3);

		Result fourth = behindTheAccount(prepared, WRONG);
		assertCode(400, "VALIDATION_FAILED", fourth);
		assertEquals(4, wrongPasswords(owner));
		assertNull(lockedUntil(owner));

		Result fifth = behindTheAccount(prepared, WRONG);
		assertCode(423, "ACCOUNT_LOCKED", fifth);
		assertEquals(5, wrongPasswords(owner));
		assertNotNull(lockedUntil(owner));

		// A locked account is refused before the password is looked at, so nothing has to wait
		try (Hold held = new Hold(ACCOUNT, owner.userId())) {
			assertCode(423, "ACCOUNT_LOCKED", prepared.call().with(passwordOf(owner)));
		}
		assertEquals(5, wrongPasswords(owner));
	}

	@ParameterizedTest
	@EnumSource
	void check_accountFreeInTime_theRightPasswordForgetsTheWrongOnes(Command command) throws Exception {
		Prepared prepared = prepared(command);
		wrongBefore(prepared.owner(), 2);

		Result done = behindTheAccount(prepared, passwordOf(prepared.owner()));

		assertEquals(204, done.status(), done.rawBody());
		assertEquals(0, wrongPasswords(prepared.owner()));
	}

	/** A session that starts for the account at the same moment refers to its row and stands in nobody's way. */
	@ParameterizedTest
	@EnumSource
	void check_accountOnlyReferredTo_isNotKeptWaiting(Command command) throws Exception {
		Prepared prepared = prepared(command);

		try (Hold held = new Hold(REFERENCE, prepared.owner().userId())) {
			Result done = prepared.call().with(passwordOf(prepared.owner()));

			assertEquals(204, done.status(), done.rawBody());
		}
	}

	// ==================== the requests ====================

	private Prepared prepared(Command command) throws Exception {
		if (command == Command.AGREEMENT_CONFIRMATION) {
			Chain chain = sent(today(), today().plusMonths(6));
			return new Prepared(chain.owner(), password -> confirmAgreement(chain, password));
		}
		Passed passed = house(unique("Password Wait"));
		String lead = passed.leadId();
		selected(lead, passed.spaceIds());
		TestUser owner = owner();
		owners.add(owner.userId());
		Issued issued = issued(lead, address(owner));
		if (command == Command.CONFIRMATION) {
			return new Prepared(owner, password -> confirm(owner, issued.requestId(), issued.code(), password, STATEMENT));
		}
		confirmed(owner, issued);
		return new Prepared(owner, password -> withdraw(owner, issued.requestId(), password));
	}

	private Result confirmAgreement(Chain chain, String password) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("currentPassword", password);
		body.put("statementVersion", OWNER_STATEMENT);
		body.put("versions", List.of(Map.of("agreementId", chain.agreementId(), "versionNo", 1)));
		return api.post(chain.owner(), ME + "/confirmations", body);
	}

	/** The answer of a command that had to wait for the account's row, which was let go as soon as it did. */
	private Result behindTheAccount(Prepared prepared, String password) throws Exception {
		Future<Result> answer;
		try (Hold held = new Hold(ACCOUNT, prepared.owner().userId())) {
			answer = executor.submit(() -> prepared.call().with(password));
			awaitWaiters(1);
		}
		return answer.get(30, TimeUnit.SECONDS);
	}

	private ScheduledFuture<?> releaseAfter(Hold held) {
		return releases.schedule(() -> {
			held.close();
			return null;
		}, LET_GO_MILLIS, TimeUnit.MILLISECONDS);
	}

	// ==================== what is stored ====================

	private void wrongBefore(TestUser owner, int count) {
		jdbc.update("update users set reauth_failed_attempts = ? where id = ?", count, owner.userId());
	}

	private int wrongPasswords(TestUser owner) {
		return count("select reauth_failed_attempts from users where id = ?", owner.userId());
	}

	private Instant lockedUntil(TestUser owner) {
		Timestamp until = jdbc.queryForObject("select reauth_locked_until from users where id = ?", Timestamp.class,
				owner.userId());
		return until == null ? null : until.toInstant();
	}

	/** The account's row, and every row of the intakes, of the agreements and of the leads. */
	private String storedRows(TestUser owner) {
		List<String> all = new ArrayList<>();
		all.add(jdbc.queryForObject("select md5(u::text) from users u where id = ?", String.class, owner.userId()));
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and (table_name like 'inventory\\_%' or table_name like 'brokerage\\_%'"
				+ " or table_name like 'owner\\_lead%') order by table_name", String.class)) {
			all.add(table + "=" + jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by r::text), ''))"
					+ " from " + table + " r", String.class));
		}
		return String.join("\n", all);
	}

	/** One line for operations, which does not say what the password was. */
	private static void assertOneWarning(String output, List<String> values) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = output.lines().filter(line -> line.contains("WARN") || line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains("A password check was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertTrue(values.stream().noneMatch(line::contains), line);
		}
	}
}
