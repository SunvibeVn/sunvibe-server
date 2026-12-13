package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.property.AdvertisingRightShareLockPostgresTest.ArmedOutboxPort;

/**
 * The photo permission withdrawal racing the other writers of an agreement on PostgreSQL (brokerage-agreement BR-5, E-17;
 * E05-S9a spec S9a-D3, S9a-D6; RC-1, RC-2, RC-3, RC-5; ADR-012 decision 2, D12-13). "X held" makes X wait at its first
 * unit-advertising outbox append, which comes after its guarded update inside its transaction (the armed outbox of
 * {@link AdvertisingRightShareLockPostgresTest}); Y then starts, and its wait is seen as an ungranted lock of this
 * database in {@code pg_locks}; X is released and commits, then Y decides on what X committed. No sleep proves an order.
 * Needs Docker; a Linux run is the evidence of a race test (testing.md).
 */
@Import(AdvertisingRightShareLockPostgresTest.ArmedOutbox.class)
class AgreementPhotoConsentConcurrencyPostgresTest extends AgreementStopApiTestBase {

	@Autowired
	private ArmedOutboxPort outbox;

	@Override
	String phonePrefix() {
		return "0896";
	}

	@AfterEach
	void releaseOutbox() {
		outbox.release();
	}

	/**
	 * RC-1 (BR-5, E-17): a termination held after its row update; the withdrawal started then waits; released, the
	 * termination commits and the withdrawal answers 409 AGREEMENT_ENDED with nothing of it written.
	 */
	@Test
	void terminationHeld_withdrawalWaitsThenAgreementEnded() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		int outboxBefore = outboxRows(chain.unitId());
		outbox.arm();
		Future<Result> termination = executor.submit(() -> terminate(sale, id, ownerWithdrew()));
		outbox.awaitReached();

		Future<Result> withdrawal = executor.submit(() -> withdraw(sale, id, AgreementPhotoConsentApiPostgresTest
				.withdrawal("INTERIOR", today(), "PHONE_CALL", "The owner called about the inside photos.")));
		int waiting = ungrantedLocksWithin(1);
		assertTrue(waiting >= 1, "the withdrawal never waited on a lock: " + waiting);
		assertFalse(withdrawal.isDone(), "the withdrawal answered while the termination held its locks");
		outbox.release();

		Result terminated = termination.get(60, TimeUnit.SECONDS);
		Result answer = withdrawal.get(60, TimeUnit.SECONDS);
		assertEquals(204, terminated.status(), terminated.rawBody());
		assertCode(409, "AGREEMENT_ENDED", answer);
		assertEquals("TERMINATED", status(id));
		assertEquals(0, recordRows(id));
		assertNull(agreementRow(id).get("interior_photos_withdrawn_on"));
		assertEquals(0, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"));
		assertEquals(outboxBefore + 1, outboxRows(chain.unitId()));
	}

	/**
	 * RC-2 (E-17): a withdrawal held after its row update; the termination started then waits; released, both commit:
	 * the record row and the agreement row's date are there and the agreement is TERMINATED.
	 */
	@Test
	void withdrawalHeld_terminationWaitsThenBothCommit() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		outbox.arm();
		Future<Result> withdrawal = executor.submit(() -> withdraw(sale, id, AgreementPhotoConsentApiPostgresTest
				.withdrawal("INTERIOR", today(), "PHONE_CALL", "The owner called about the inside photos.")));
		outbox.awaitReached();

		Future<Result> termination = executor.submit(() -> terminate(sale, id, ownerWithdrew()));
		int waiting = ungrantedLocksWithin(1);
		assertTrue(waiting >= 1, "the termination never waited on a lock: " + waiting);
		assertFalse(termination.isDone(), "the termination answered while the withdrawal held its locks");
		outbox.release();

		Result withdrawn = withdrawal.get(60, TimeUnit.SECONDS);
		Result terminated = termination.get(60, TimeUnit.SECONDS);
		assertEquals(204, withdrawn.status(), withdrawn.rawBody());
		assertEquals(204, terminated.status(), terminated.rawBody());
		assertEquals(1, recordRows(id));
		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(today()), row.get("interior_photos_withdrawn_on"));
		assertEquals("TERMINATED", row.get("status"));
		List<String> events = events(id);
		assertEquals(List.of("PHOTO_CONSENT_WITHDRAWN 1 " + sale.userId(), "TERMINATED 1 " + sale.userId()),
				events.subList(events.size() - 2, events.size()));
	}

	/**
	 * RC-3 (E-17): an activation held after its row update; the withdrawal started then waits, then commits on the
	 * activated agreement; the answer after the version started holds the interior off, the version signed on the
	 * reported date.
	 */
	@Test
	void activationHeld_withdrawalWaitsThenItemOffAfterStart() throws Exception {
		Chain chain = confirmed(today(), today().plusMonths(6));
		String id = chain.agreementId();
		outbox.arm();
		Future<Result> activation = executor.submit(() -> activate(admin, id));
		outbox.awaitReached();

		Future<Result> withdrawal = executor.submit(() -> withdraw(sale, id, AgreementPhotoConsentApiPostgresTest
				.withdrawal("INTERIOR", today(), "IN_PERSON", "The owner said it at the signing.")));
		int waiting = ungrantedLocksWithin(1);
		assertTrue(waiting >= 1, "the withdrawal never waited on a lock: " + waiting);
		assertFalse(withdrawal.isDone(), "the withdrawal answered while the activation held its locks");
		outbox.release();

		Result activated = activation.get(60, TimeUnit.SECONDS);
		Result withdrawn = withdrawal.get(60, TimeUnit.SECONDS);
		assertEquals(204, activated.status(), activated.rawBody());
		assertEquals(204, withdrawn.status(), withdrawn.rawBody());
		assertEquals("ACTIVE", status(id));
		assertEquals("EFFECTIVE", versionStatus(id, 1));
		assertEquals(Date.valueOf(today()), agreementRow(id).get("interior_photos_withdrawn_on"));
		List<String> events = events(id);
		assertEquals(List.of("ACTIVATED 1 " + admin.userId(), "PHOTO_CONSENT_WITHDRAWN 1 " + sale.userId()),
				events.subList(events.size() - 2, events.size()));
		AdvertisingRightView answer = answer(chain);
		assertTrue(answer.allowed(), answer.toString());
		assertFalse(answer.interiorPhotos(), answer.toString());
	}

	/**
	 * RC-5 (S9a-D3): two withdrawals of one agreement, the first held after its row update; the second waits, then
	 * commits on what the first committed: the later date per item, two record rows, two history rows, two outbox rows.
	 */
	@Test
	void twoWithdrawals_secondWaitsThenLaterDatePerItem() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		LocalDate later = today().minusDays(1);
		LocalDate earlier = today().minusDays(3);
		int outboxBefore = outboxRows(chain.unitId());
		outbox.arm();
		Future<Result> first = executor.submit(() -> withdraw(sale, id, AgreementPhotoConsentApiPostgresTest
				.withdrawal("EXTERIOR", later, "MESSAGE", "The owner wrote about the outside photos.")));
		outbox.awaitReached();

		Future<Result> second = executor.submit(() -> withdraw(leader, id, AgreementPhotoConsentApiPostgresTest
				.withdrawal("BOTH", earlier, "EMAIL", "The owner emailed about every photo.")));
		int waiting = ungrantedLocksWithin(1);
		assertTrue(waiting >= 1, "the second withdrawal never waited on a lock: " + waiting);
		assertFalse(second.isDone(), "the second withdrawal answered while the first held its locks");
		outbox.release();

		Result firstAnswer = first.get(60, TimeUnit.SECONDS);
		Result secondAnswer = second.get(60, TimeUnit.SECONDS);
		assertEquals(204, firstAnswer.status(), firstAnswer.rawBody());
		assertEquals(204, secondAnswer.status(), secondAnswer.rawBody());
		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(earlier), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(later), row.get("exterior_photos_withdrawn_on"));
		assertEquals(2, recordRows(id));
		assertEquals(2, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"));
		assertEquals(outboxBefore + 2, outboxRows(chain.unitId()));
	}

	// ==================== helpers ====================

	private Result withdraw(TestUser caller, String agreementId, Map<String, Object> body) throws Exception {
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/photo-consent-withdrawals", body);
	}

	private int recordRows(String agreementId) {
		return count("select count(*) from brokerage_agreement_photo_consent_withdrawals where agreement_id = ?",
				agreementId);
	}

	/**
	 * The ungranted locks of this database ({@code pg_locks} filtered by {@code current_database()}, testing.md), polled
	 * until at least {@code expected} show or 30 s pass; answers the last count, for the caller to assert.
	 */
	private int ungrantedLocksWithin(int expected) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		int seen = ungrantedLocks();
		while (seen < expected && System.nanoTime() < deadline) {
			Thread.sleep(20);
			seen = ungrantedLocks();
		}
		return seen;
	}

	private int ungrantedLocks() {
		return count("select count(*) from pg_locks l join pg_stat_activity a on a.pid = l.pid where not l.granted"
				+ " and a.datname = current_database()");
	}
}
