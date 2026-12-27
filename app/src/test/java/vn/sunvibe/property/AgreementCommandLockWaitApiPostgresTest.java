package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.LogLines;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * How long a command of a brokerage agreement waits for a lock that another transaction holds (SV-472), with three seconds
 * for each wait and seven for the whole here: over HTTP, the lead's row or the agreement's held on another connection.
 * Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s" })
@ExtendWith(OutputCaptureExtension.class)
class AgreementCommandLockWaitApiPostgresTest extends AgreementStopApiTestBase {

	/** What every writer of a lead takes; it lets the key-share locks of new history rows pass. */
	private static final String LEAD = "select id from owner_leads where id = ? for no key update";
	private static final String SIGNATORY = "Tran Thi B";
	private static final String WITHDRAWAL_SOURCE = "The owner called the office line.";
	/** A command without a limit ends then, so that a red run shows how long it waited. */
	private static final long LET_GO_MILLIS = 12_000;

	/** The commands, each with what the log calls it and its answer when nothing is in the way. */
	private enum Sent {
		CREATION("draft creation", 201),
		CREATION_BEHIND_AN_ENDED_AGREEMENT("draft creation", 201),
		EDIT("draft edit", 204),
		EDIT_BEHIND_THE_AGREEMENT("draft edit", 204),
		SENDING("draft submission", 204),
		PAPER_RECORDS("paper record", 204),
		PAPER_RECORDS_BEHIND_THE_AGREEMENT("paper record", 204),
		NOT_SIGNED("signing refusal", 204),
		NEW_DRAFT("new draft", 204),
		ACTIVATION("version activation", 204),
		ACTIVATION_REFUSAL("refused activation", 204),
		CONFIRMATION("landlord confirmation", 204),
		REJECTION("landlord rejection", 204),
		SUSPENSION("suspension", 204),
		SUSPENSION_BEHIND_THE_AGREEMENT("suspension", 204),
		SUSPENSION_RELEASE("suspension release", 204),
		TERMINATION("termination", 204),
		PHOTO_CONSENT_WITHDRAWAL("photo permission withdrawal", 204),
		PHOTO_CONSENT_WITHDRAWAL_BEHIND_THE_AGREEMENT("photo permission withdrawal", 204),
		CANCELLATION("cancellation", 204);

		private final String logged;
		private final int done;

		Sent(String logged, int done) {
			this.logged = logged;
			this.done = done;
		}
	}

	/** Its call, the lock that stands in its way, and values of it that no log line may hold. */
	private record Command(Callable<Result> call, Callable<Hold> hold, List<String> values) {
	}

	private final ScheduledExecutorService releases = Executors.newScheduledThreadPool(3);

	@Override
	String phonePrefix() {
		return "0823";
	}

	@AfterAll
	void stopReleases() {
		releases.shutdownNow();
	}

	@ParameterizedTest
	@EnumSource
	void command_lockHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(Sent sent, CapturedOutput output)
			throws Exception {
		Command command = command(sent);
		String before = storedRows();
		int logged = output.getAll().length();

		try (Hold held = command.hold().call()) {
			ScheduledFuture<?> letGo = releaseAfter(held, LET_GO_MILLIS);
			long start = System.nanoTime();
			Result refused = command.call().call();
			long millis = millisSince(start);
			letGo.cancel(false);

			assertChangeInProgress(refused, millis);
			// The lower bound only shows that the wait was real and not refused at once; the database measures the limit
			// with its own clock, so it stays half a second under it
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}

		assertOneWarning(output.getAll().substring(logged), sent.logged, command.values());
		Result again = command.call().call();
		assertEquals(sent.done, again.status(), again.rawBody());
	}

	/**
	 * No wait reaches its own limit, so the bound ends the command: the leads of a batch let go one after the other, the
	 * agreement never. At the end two seconds are left, a second less than a wait may last.
	 */
	@Test
	void paperRecords_rowsHeldInTurn_endWithinTheirBound_andStoreNothing(CapturedOutput output) throws Exception {
		TestUser owner = owner();
		owners.add(owner.userId());
		List<Chain> chains = List.of(sentTo(owner), sentTo(owner));
		List<String> leads = chains.stream().map(Chain::leadId).sorted().toList();
		String firstAgreement = chains.stream().map(Chain::agreementId).sorted().toList().getFirst();
		Callable<Result> call = paperRecord(chains);
		String before = storedRows();
		int logged = output.getAll().length();

		// In the order the command locks them
		try (Hold first = new Hold(LEAD, leads.get(0)); Hold second = new Hold(LEAD, leads.get(1));
				Hold row = holdAgreementRow(firstAgreement)) {
			long start = System.nanoTime();
			releaseAfter(first, 2_500);
			releaseAfter(second, 5_000);
			ScheduledFuture<?> letGo = releaseAfter(row, LET_GO_MILLIS);
			Result refused = call.call();
			long millis = millisSince(start);
			letGo.cancel(false);

			assertChangeInProgress(refused, millis);
			// Half a second under the earliest end, which is the bound without its rounded last second
			assertTrue(millis >= 5_500 && millis < 8_500, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}
		assertTrue(output.getAll().substring(logged).contains("A paper record was refused: it did not end in time"),
				"the bound ended it, not the wait for the last lock");

		Result again = call.call();
		assertEquals(204, again.status(), again.rawBody());
	}

	// ==================== the requests ====================

	private Command command(Sent sent) throws Exception {
		LocalDate start = today();
		LocalDate end = today().plusMonths(6);
		return switch (sent) {
			case CREATION -> {
				Chain chain = drafted(start, end);
				assertEquals(204, cancel(sale, chain.agreementId(), rowVersion(chain.agreementId())).status());
				yield behindLead(chain, () -> createResult(sale, chain.leadId(), chain.unitId()));
			}
			case CREATION_BEHIND_AN_ENDED_AGREEMENT -> {
				Chain chain = inEffect();
				movePeriod(chain.agreementId(), 1, today().minusMonths(3), today().minusDays(1));
				yield behindAgreement(chain, () -> createResult(sale, chain.leadId(), chain.unitId()));
			}
			case EDIT -> {
				Chain chain = drafted(start, end);
				yield behindLead(chain, edit(chain));
			}
			case EDIT_BEHIND_THE_AGREEMENT -> {
				Chain chain = drafted(start, end);
				yield behindAgreement(chain, edit(chain));
			}
			case SENDING -> {
				Chain chain = drafted(start, end);
				long version = rowVersion(chain.agreementId());
				yield behindLead(chain, () -> submission(chain.agreementId(), version));
			}
			case PAPER_RECORDS -> {
				Chain chain = sent(start, end);
				yield behindLead(chain, paperRecord(chain));
			}
			case PAPER_RECORDS_BEHIND_THE_AGREEMENT -> {
				Chain chain = sent(start, end);
				yield behindAgreement(chain, paperRecord(chain));
			}
			case NOT_SIGNED -> {
				Chain chain = sent(start, end);
				Map<String, Object> body = new LinkedHashMap<>();
				body.put("expectedDataVersion", rowVersion(chain.agreementId()));
				body.put("versionNo", 1);
				body.put("reason", "The rent is too low.");
				yield behindLead(chain, () -> api.post(sale, AGREEMENTS + "/" + chain.agreementId() + "/owner-refusal", body));
			}
			case NEW_DRAFT -> {
				Chain chain = sent(start, end);
				assertEquals(204, reject(chain.owner(), chain.agreementId(), 1).status());
				long version = rowVersion(chain.agreementId());
				yield behindLead(chain, () -> openDraft(chain.agreementId(), version));
			}
			case ACTIVATION -> {
				Chain chain = confirmed(start, end);
				yield behindLead(chain, () -> activate(admin, chain.agreementId()));
			}
			case ACTIVATION_REFUSAL -> {
				Chain chain = confirmed(start, end);
				Map<String, Object> body = new LinkedHashMap<>();
				body.put("expectedDataVersion", rowVersion(chain.agreementId()));
				body.put("versionNo", 1);
				body.put("reasonType", "DOCUMENT_DIFFERS");
				yield behindLead(chain,
						() -> api.post(admin, AGREEMENTS + "/" + chain.agreementId() + "/activation-refusal", body));
			}
			case CONFIRMATION -> {
				Chain chain = sent(start, end);
				yield behindAgreement(chain, () -> confirmResult(chain.owner(), chain.agreementId(), 1));
			}
			case REJECTION -> {
				Chain chain = sent(start, end);
				yield behindAgreement(chain, () -> reject(chain.owner(), chain.agreementId(), 1));
			}
			case SUSPENSION -> {
				Chain chain = inEffect();
				yield behindLead(chain, suspension(chain));
			}
			case SUSPENSION_BEHIND_THE_AGREEMENT -> {
				Chain chain = inEffect();
				yield behindAgreement(chain, suspension(chain));
			}
			case SUSPENSION_RELEASE -> {
				Chain chain = inEffect();
				suspended(admin, chain.agreementId());
				yield behindAgreement(chain, () -> releaseSuspension(admin, chain.agreementId()));
			}
			case TERMINATION -> {
				Chain chain = inEffect();
				yield behindAgreement(chain, () -> terminate(admin, chain.agreementId(), ownerWithdrew()));
			}
			case PHOTO_CONSENT_WITHDRAWAL -> {
				Chain chain = inEffect();
				yield new Command(photoConsentWithdrawal(chain), () -> new Hold(LEAD, chain.leadId()),
						withdrawalValues(chain));
			}
			case PHOTO_CONSENT_WITHDRAWAL_BEHIND_THE_AGREEMENT -> {
				Chain chain = inEffect();
				yield new Command(photoConsentWithdrawal(chain), () -> holdAgreementRow(chain.agreementId()),
						withdrawalValues(chain));
			}
			case CANCELLATION -> {
				Chain chain = drafted(start, end);
				long version = rowVersion(chain.agreementId());
				yield behindLead(chain, () -> cancel(sale, chain.agreementId(), version));
			}
		};
	}

	private Callable<Result> edit(Chain chain) {
		Map<String, Object> body = AgreementFeePolicyApiPostgresTest.complete(rowVersion(chain.agreementId()));
		body.put("startDate", today().toString());
		body.put("endDate", today().plusMonths(5).toString());
		return () -> api.put(sale, AGREEMENTS + "/" + chain.agreementId() + "/draft", body);
	}

	private Result submission(String agreementId, long version) throws Exception {
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/draft/submission", Map.of("expectedDataVersion", version));
	}

	private Callable<Result> suspension(Chain chain) {
		return () -> suspendAgreement(admin, chain.agreementId(), "COMPLAINT", "Tenant reported a different price.");
	}

	private Callable<Result> photoConsentWithdrawal(Chain chain) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", "INTERIOR");
		body.put("reportedOn", today().toString());
		body.put("channel", "PHONE_CALL");
		body.put("source", WITHDRAWAL_SOURCE);
		return () -> api.post(sale, AGREEMENTS + "/" + chain.agreementId() + "/photo-consent-withdrawals", body);
	}

	/** brokerage-agreement BR-17: the source and the channel are private, so no log line holds them. */
	private static List<String> withdrawalValues(Chain chain) {
		return List.of(chain.leadId(), chain.agreementId(), chain.unitId(), WITHDRAWAL_SOURCE, "PHONE_CALL");
	}

	/** {@link #sent} for an owner who has another house. */
	private Chain sentTo(TestUser owner) throws Exception {
		Passed passed = house(unique("Lock Wait Street"));
		checked(passed, owner);
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		String propertyId = completed(passed.leadId()).path("propertyId").asString();
		String unit = blockOk(sale, passed.leadId()).path("readiness").path("units").path(0).path("unitId").asString();
		units.add(unit);
		Chain chain = new Chain(passed.leadId(), owner, propertyId, unit, create(sale, passed.leadId(), unit));
		saveComplete(chain.agreementId(), today(), today().plusMonths(6));
		send(chain.agreementId());
		return chain;
	}

	private Callable<Result> paperRecord(Chain chain) {
		return paperRecord(List.of(chain));
	}

	private Callable<Result> paperRecord(List<Chain> chains) {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", "CONTRACT");
		document.put("number", "HDMG-2026/472");
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", SIGNATORY);
		document.put("sunvibeSignatoryName", "Nguyen Van A");
		document.put("sunvibeSignatoryTitle", "Director");
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", RecordingStatement.VERSION);
		body.put("document", document);
		body.put("versions", chains.stream().map(chain -> Map.of("agreementId", chain.agreementId(), "versionNo", 1,
				"expectedDataVersion", rowVersion(chain.agreementId()))).toList());
		return () -> api.post(sale, AGREEMENTS + "/paper-records", body);
	}

	private Command behindLead(Chain chain, Callable<Result> call) {
		return new Command(call, () -> new Hold(LEAD, chain.leadId()), values(chain));
	}

	private Command behindAgreement(Chain chain, Callable<Result> call) {
		return new Command(call, () -> holdAgreementRow(chain.agreementId()), values(chain));
	}

	private static List<String> values(Chain chain) {
		return List.of(chain.leadId(), chain.agreementId(), chain.unitId(), SIGNATORY);
	}

	// ==================== time ====================

	private ScheduledFuture<?> releaseAfter(Hold held, long millis) {
		return releases.schedule(() -> {
			held.close();
			return null;
		}, millis, TimeUnit.MILLISECONDS);
	}

	private static long millisSince(long start) {
		return Duration.ofNanos(System.nanoTime() - start).toMillis();
	}

	// ==================== what is stored ====================

	/** Every row of the agreements, of the leads and of the outbox. */
	private String storedRows() {
		List<String> all = new ArrayList<>();
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and (table_name like 'brokerage\\_%' or table_name like 'owner\\_lead%'"
				+ " or table_name = 'outbox_events') order by table_name", String.class)) {
			all.add(table + "=" + jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by r::text), ''))"
					+ " from " + table + " r", String.class));
		}
		return String.join("\n", all);
	}

	private static void assertChangeInProgress(Result refused, long millis) {
		assertEquals(503, refused.status(), "after " + millis + " ms: " + refused.rawBody());
		assertEquals("CHANGE_IN_PROGRESS", refused.body().path("code").asString());
		assertEquals("2", refused.header("Retry-After"));
		assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
				refused.body().path("message").asString());
	}

	/** One line for operations, which tells this 503 from a fault; no value of the request. */
	private static void assertOneWarning(String output, String logged, List<String> values) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = LogLines.warningsAndErrors(output);
		assertEquals(1, lines.stream().filter(line -> line.contains("A " + logged + " was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertTrue(values.stream().noneMatch(line::contains), line);
		}
	}
}
