package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;

/**
 * The recorded photo permission withdrawal racing the other writers of its agreement and the locked read of the published
 * answer on PostgreSQL (brokerage-agreement BR-5, BR-9, E-17; ADR-012 decision 2; E05-S9b spec S9b-D3, S9b-D6; RC-1 to
 * RC-5). The first side is held after its guarded update, or while it holds the agreement row FOR SHARE; the second one
 * starts, this database shows that it waits, and only then the first side commits. Needs Docker; a Linux run is the
 * evidence of a race test (testing.md).
 */
class AgreementPhotoConsentConcurrencyPostgresTest extends AgreementStopApiTestBase {

	private static final String SOURCE = "The owner called the office line.";
	private static final String EVENT = "PHOTO_CONSENT_WITHDRAWN";

	@Override
	String phonePrefix() {
		return "0826";
	}

	/** RC-1: the withdrawal waits for the termination's commit, then reads an ended agreement and writes nothing. */
	@Test
	void terminationHeld_withdrawal_waitsThenAgreementEnded() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();

		List<Result> answers = heldThenSecond(() -> terminate(sale, id, ownerWithdrew()),
				() -> withdraw(id, "INTERIOR", today()));

		assertEquals(204, answers.get(0).status(), answers.get(0).rawBody());
		assertCode(409, "AGREEMENT_ENDED", answers.get(1));
		assertEquals("TERMINATED", status(id));
		assertEquals(List.of(), records(id));
		assertEquals(0, eventCount(id, EVENT));
		assertEquals("TERMINATED 1 " + sale.userId(), events(id).getLast());
		assertNull(withdrawnOn(id, "interior"));
		assertNull(withdrawnOn(id, "exterior"));
	}

	/** RC-2: the termination waits for the withdrawal's commit, then ends the agreement; the record and its date stay. */
	@Test
	void withdrawalHeld_termination_bothCommitDateKept() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();

		List<Result> answers = heldThenSecond(() -> withdraw(id, "INTERIOR", today()),
				() -> terminate(sale, id, ownerWithdrew()));

		assertEquals(204, answers.get(0).status(), answers.get(0).rawBody());
		assertEquals(204, answers.get(1).status(), answers.get(1).rawBody());
		assertEquals("TERMINATED", status(id));
		assertEquals(List.of("INTERIOR " + today()), records(id));
		assertEquals(today(), withdrawnOn(id, "interior"));
		assertNull(withdrawnOn(id, "exterior"));
		List<String> events = events(id);
		assertEquals(List.of(EVENT + " 1 " + sale.userId(), "TERMINATED 1 " + sale.userId()),
				events.subList(events.size() - 2, events.size()));
	}

	/**
	 * RC-3: the withdrawal waits for the activation's commit, then is recorded: the version, whose paper is dated the same
	 * day, may be advertised and answers the interior off.
	 */
	@Test
	void activationHeld_withdrawal_waitsThenInteriorOff() throws Exception {
		Chain chain = confirmed(today(), today().plusMonths(6));
		String id = chain.agreementId();

		List<Result> answers = heldThenSecond(() -> activate(admin, id), () -> withdraw(id, "INTERIOR", today()));

		assertEquals(204, answers.get(0).status(), answers.get(0).rawBody());
		assertEquals(204, answers.get(1).status(), answers.get(1).rawBody());
		assertEquals("ACTIVE", status(id));
		assertEquals("EFFECTIVE", versionStatus(id, 1));
		assertEquals(List.of("INTERIOR " + today()), records(id));
		AdvertisingRightView answer = answer(chain);
		assertTrue(answer.allowed(), answer.toString());
		assertFalse(answer.interiorPhotos(), answer.toString());
	}

	/**
	 * RC-4 (ADR-012 decision 2): a transaction holds the locked read of the published answer, which says the interior is
	 * on; the withdrawal waits for its commit, and the next locked read answers it off.
	 */
	@Test
	void shareLockReadHeld_withdrawal_waitsNextReadOff() throws Exception {
		Chain chain = inEffect();
		AtomicReference<AdvertisingRightView> locked = new AtomicReference<>();
		Future<Result> withdrawing;
		try (Hold read = new Hold(() -> locked.set(underShareLock(chain)))) {
			withdrawing = executor.submit(() -> withdraw(chain.agreementId(), "INTERIOR", today()));
			awaitWaiters(1);
			assertFalse(withdrawing.isDone(), "the withdrawal finished while the row was held FOR SHARE");
		}

		Result answer = withdrawing.get(60, TimeUnit.SECONDS);

		assertEquals(204, answer.status(), answer.rawBody());
		assertTrue(locked.get().allowed(), locked.get().toString());
		assertTrue(locked.get().interiorPhotos(), locked.get().toString());
		AdvertisingRightView next = new TransactionTemplate(transactionManager).execute(status -> underShareLock(chain));
		assertTrue(next.allowed(), next.toString());
		assertFalse(next.interiorPhotos(), next.toString());
	}

	/**
	 * RC-5: of two withdrawals the second waits for the first one's commit and builds on it: the row keeps the later date
	 * of each item, and each withdrawal leaves its record, its history row and its event for each consumer.
	 */
	@Test
	void twoWithdrawals_firstHeld_laterDatePerItem() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		LocalDate yesterday = today().minusDays(1);
		int outbox = outboxRows(chain.unitId());
		int listing = listingRows(chain.unitId());
		long rowVersion = rowVersion(id);

		List<Result> answers = heldThenSecond(() -> withdraw(id, "INTERIOR", today()), () -> withdraw(id, "BOTH", yesterday));

		assertEquals(204, answers.get(0).status(), answers.get(0).rawBody());
		assertEquals(204, answers.get(1).status(), answers.get(1).rawBody());
		assertEquals(List.of("BOTH " + yesterday, "INTERIOR " + today()), records(id));
		assertEquals(today(), withdrawnOn(id, "interior"));
		assertEquals(yesterday, withdrawnOn(id, "exterior"));
		assertEquals(rowVersion + 2, rowVersion(id));
		assertEquals(2, eventCount(id, EVENT));
		assertEquals(outbox + 2, outboxRows(chain.unitId()));
		assertEquals(listing + 2, listingRows(chain.unitId()));
	}

	// ==================== helpers ====================

	/**
	 * Runs {@code first} until it waits at its history insert after its guarded update, starts {@code second}, waits until
	 * both wait on a lock, then lets {@code first} commit; answers both results, {@code first}'s first.
	 */
	private List<Result> heldThenSecond(Callable<Result> first, Callable<Result> second) throws Exception {
		Future<Result> held;
		Future<Result> waiting;
		try (Hold history = holdHistory()) {
			held = executor.submit(first);
			awaitWaiters(1);
			waiting = executor.submit(second);
			awaitWaiters(2);
			assertFalse(waiting.isDone(), "the second finished while the first held its rows");
		}
		return List.of(held.get(60, TimeUnit.SECONDS), waiting.get(60, TimeUnit.SECONDS));
	}

	private AdvertisingRightView underShareLock(Chain chain) {
		return advertisingRights.answerUnderShareLock(new AdvertisingPair(chain.unitId(), chain.agreementId()),
				Instant.now()).orElseThrow();
	}

	private Result withdraw(String agreementId, String type, LocalDate reportedOn) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		body.put("reportedOn", reportedOn.toString());
		body.put("channel", "PHONE_CALL");
		body.put("source", SOURCE);
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/photo-consent-withdrawals", body);
	}

	/** The agreement's records as "type day", by type. */
	private List<String> records(String agreementId) {
		return jdbc.queryForList("select withdrawal_type || ' ' || reported_on from"
				+ " brokerage_agreement_photo_consent_withdrawals where agreement_id = ? order by withdrawal_type",
				String.class, agreementId);
	}

	/** The date the agreement's row keeps for that item, {@code interior} or {@code exterior}; null when none. */
	private LocalDate withdrawnOn(String agreementId, String item) {
		Date value = (Date) agreementRow(agreementId).get(item + "_photos_withdrawn_on");
		return value == null ? null : value.toLocalDate();
	}

	/** The unit's outbox rows of listing's consumer; the base counts the test consumer's. */
	private int listingRows(String unitId) {
		return count("select count(*) from outbox_events where aggregate_id = ? and consumer = ?", unitId,
				AgreementStopTestSubscription.LISTING_UNIT_ADVERTISING);
	}
}
