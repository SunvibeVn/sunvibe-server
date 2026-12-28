package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;

/**
 * Landlord records through their repository on a real PostgreSQL (property-create paper-owner spec 4.2, 4.5, 6.1): one
 * live record per phone whoever comes first, a read after a lock sees the latest commit, and a held record does not
 * stop its history. A race is forced: the second transaction is proven to wait in {@code pg_stat_activity} before the
 * first one ends. The annotations are the persistence tests' set, so they share one context (SV-322). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LandlordPartyRepositoryPostgresTest {

	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private static final String CREATOR = "01LPTYSALE0000000000000001";
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	private final ExecutorService executor = Executors.newCachedThreadPool();

	@Autowired
	private LandlordPartyDomainRepository parties;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@AfterAll
	void stopExecutor() {
		executor.shutdownNow();
	}

	// ==================== what a row keeps ====================

	@Test
	void insertIfAbsent_newPhone_storesTheRecord() {
		LandlordParty party = party(phone());

		assertTrue(tx(() -> parties.insertIfAbsent(party)));

		assertEquals(valuesOf(party), valuesOf(read(party.getId())));
	}

	/** Two records, because a discarded one holds no check, mark or pending value. */
	@Test
	void update_everyField_survives() {
		LandlordParty checked = inserted(phone());
		LandlordParty rechecked = LandlordParty.load(checked.getId(), "Landlord Two", phone(),
				LandlordPartyState.STOPPED, 2, NOW.plusSeconds(1), NOW.plusSeconds(2), "Landlord Three", phone(),
				id("CREA"), id("NAME"), id("PHON"), id("PNAM"), id("PPHO"), null, null, 5L,
				NOW.minusSeconds(3), NOW.plusSeconds(4));
		run(() -> parties.update(rechecked));
		assertEquals(valuesOf(rechecked), valuesOf(read(checked.getId())));

		LandlordParty unused = inserted(phone());
		LandlordParty forgotten = LandlordParty.load(unused.getId(), null, null, LandlordPartyState.ACTIVE, 0,
				null, null, null, null, CREATOR, null, null, null, null, NOW.plusSeconds(5), NOW.plusSeconds(6), 2L,
				NOW, NOW.plusSeconds(6));
		run(() -> parties.update(forgotten));
		assertEquals(valuesOf(forgotten), valuesOf(read(unused.getId())));
	}

	/** The facts a standing is read from: no name, no pending value. */
	@Test
	void findStandings_everyFact() {
		LandlordParty plain = inserted(phone());
		LandlordParty stopped = LandlordParty.load(inserted(phone()).getId(), "Landlord Two", null,
				LandlordPartyState.STOPPED, 3, NOW, NOW, "Landlord Three", phone(), CREATOR, CREATOR, CREATOR, CREATOR, CREATOR,
				null, null, 1L, NOW, NOW);
		run(() -> parties.update(stopped));
		LandlordParty discarded = LandlordParty.load(inserted(phone()).getId(), "Landlord Four", phone(),
				LandlordPartyState.ACTIVE, 0, null, null, null, null, CREATOR, CREATOR, CREATOR, null, null, NOW, null, 1L, NOW,
				NOW);
		run(() -> parties.update(discarded));

		List<LandlordStandingFacts> found = tx(() -> parties.findStandings(List.of(discarded.getId(), stopped.getId(),
				plain.getId(), LandlordPartyId.of(id("NONE")))));

		assertEquals(Set.of(
				new LandlordStandingFacts(plain.getId().getValue(), LandlordPartyState.ACTIVE, 0, false, plain.getPhone(), false),
				new LandlordStandingFacts(stopped.getId().getValue(), LandlordPartyState.STOPPED, 3, true, null, false),
				new LandlordStandingFacts(discarded.getId().getValue(), LandlordPartyState.ACTIVE, 0, false,
						discarded.getPhone(), true)), Set.copyOf(found));
		assertEquals(3, found.size());
		assertEquals(List.of(), parties.findStandings(List.of()));
	}

	/** Each type with exactly what it needs, so the enum and the CHECKs of the table agree. */
	@ParameterizedTest
	@EnumSource
	void recordHistory_eachType_survives(LandlordPartyHistoryType type) {
		LandlordPartyId party = inserted(phone()).getId();
		List<LandlordPartyHistoryEntry> written = new ArrayList<>();
		if (type.needsCheck()) {
			written.add(entry(type, party, NOW, new ContactCheck(NOW, CheckMethod.CALL,
					Set.of(CheckNumber.LEAD_PHONE, CheckNumber.ORIGINAL_DOCUMENT_PHONE),
					LeadSender.OTHER_NOT_STAFF, "v1")));
			written.add(entry(type, party, NOW,
					new ContactCheck(NOW, CheckMethod.IN_PERSON, Set.of(), LeadSender.LANDLORD, "v1")));
		} else {
			written.add(entry(type, party, NOW, null));
		}

		run(() -> written.forEach(parties::recordHistory));

		assertEquals(written, tx(() -> parties.findHistory(party)));
	}

	/** Rows of one command share their time; the id then keeps their order. An earlier time comes first. */
	@Test
	void findHistory_sameMoment_keepsTheOrderWritten() {
		LandlordPartyId party = inserted(phone()).getId();
		LandlordPartyHistoryEntry first = entry(LandlordPartyHistoryType.CREATED, party, NOW, null);
		LandlordPartyHistoryEntry second = entry(LandlordPartyHistoryType.NAME_OR_PHONE_CORRECTED, party, NOW, null);
		LandlordPartyHistoryEntry earlier = entry(LandlordPartyHistoryType.CONTACT_CHANGED, party, NOW.minusSeconds(60),
				null);

		run(() -> List.of(second, first, earlier).forEach(parties::recordHistory));

		assertEquals(List.of(earlier, first, second), tx(() -> parties.findHistory(party)));
	}

	private void recorded(LandlordPartyHistoryType type, LandlordPartyId party, String leadId, Instant at, LeadSender senderOrNull) {
		ContactCheck check = senderOrNull == null ? null
				: new ContactCheck(at, CheckMethod.IN_PERSON, Set.of(), senderOrNull, "v1");
		run(() -> parties.recordHistory(new LandlordPartyHistoryEntry((long) SEQUENCE.incrementAndGet(), party, type, CREATOR, leadId,
				null, "Called back", check, null, at)));
	}

	private LeadPhoneMarks marks(String leadId) {
		return tx(() -> parties.leadPhoneMarks(leadId));
	}

	/** Each record drops and takes back for itself: one that took the number back says nothing about another. */
	@Test
	void leadPhoneMarks_droppedThenRestored() {
		String lead = id("LEAD");
		LandlordPartyId first = inserted(phone()).getId();
		LandlordPartyId second = inserted(phone()).getId();
		recorded(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, first, id("LEAD"), NOW, null);
		assertEquals(new LeadPhoneMarks(false, false), marks(lead));

		recorded(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, first, lead, NOW, null);
		assertEquals(new LeadPhoneMarks(false, true), marks(lead));
		recorded(LandlordPartyHistoryType.LEAD_PHONE_RESTORED, second, lead, NOW.plusSeconds(1), null);
		assertEquals(new LeadPhoneMarks(false, true), marks(lead));
		recorded(LandlordPartyHistoryType.LEAD_PHONE_RESTORED, first, lead, NOW, null);
		assertEquals(new LeadPhoneMarks(false, false), marks(lead), "of one moment, the later id is the newer one");

		recorded(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, second, lead, NOW.plusSeconds(2), null);
		assertEquals(new LeadPhoneMarks(false, true), marks(lead));
		recorded(LandlordPartyHistoryType.LEAD_PHONE_RESTORED, second, lead, NOW.plusSeconds(3), null);
		recorded(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, first, lead, NOW.plusSeconds(4), null);
		assertEquals(new LeadPhoneMarks(false, true), marks(lead));
	}

	/** Staff sent the lead: as a check of the contact heard it, or as the checker recorded it alone (PL-16). */
	@Test
	void leadPhoneMarks_staffInTheHistory() {
		LandlordPartyId party = inserted(phone()).getId();
		String kept = id("LEAD");
		recorded(LandlordPartyHistoryType.CONTACT_KEPT, party, kept, NOW, LeadSender.OTHER_NOT_STAFF);
		assertEquals(new LeadPhoneMarks(false, false), marks(kept));
		recorded(LandlordPartyHistoryType.CONTACT_KEPT, party, kept, NOW, LeadSender.STAFF);
		assertEquals(new LeadPhoneMarks(true, false), marks(kept));

		String alone = id("LEAD");
		recorded(LandlordPartyHistoryType.LEAD_SENT_BY_STAFF, party, alone, NOW, null);
		assertEquals(new LeadPhoneMarks(true, false), marks(alone));
	}

	/** Several leads in one read, each with its own marks; a lead that nothing was said about has none. */
	@Test
	void leadPhoneMarks_ofLeads_eachItsOwn() {
		LandlordPartyId party = inserted(phone()).getId();
		String dropped = id("LEAD");
		String sentByStaff = id("LEAD");
		String neither = id("LEAD");
		recorded(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, party, dropped, NOW, null);
		recorded(LandlordPartyHistoryType.LEAD_SENT_BY_STAFF, party, sentByStaff, NOW, null);

		assertEquals(Map.of(dropped, new LeadPhoneMarks(false, true), sentByStaff, new LeadPhoneMarks(true, false), neither,
				new LeadPhoneMarks(false, false)), tx(() -> parties.leadPhoneMarks(List.of(dropped, sentByStaff, neither))));
		assertEquals(Map.of(), tx(() -> parties.leadPhoneMarks(List.of())));
	}

	/** Who released since a lead was marked, for one that is marked now; what another record left on it is not asked. */
	@Test
	void dropActorsByLead_latestOfThisRecord() {
		LandlordPartyId party = inserted(phone()).getId();
		LandlordPartyId other = inserted(phone()).getId();
		String marked = id("LEAD");
		String takenBack = id("LEAD");
		String markedAgain = id("LEAD");
		dropped("01FIRST", party, marked, NOW);
		dropped("01SECOND", party, takenBack, NOW);
		recorded(LandlordPartyHistoryType.LEAD_PHONE_RESTORED, party, takenBack, NOW, null);
		dropped("01FIRST", party, markedAgain, NOW);
		recorded(LandlordPartyHistoryType.LEAD_PHONE_RESTORED, party, markedAgain, NOW.plusSeconds(1), null);
		dropped("01THIRD", party, markedAgain, NOW.plusSeconds(2));
		dropped("01OTHER", other, takenBack, NOW.plusSeconds(3));
		actedBy("01BEFORE", LandlordPartyHistoryType.PHONE_RELEASED, party, NOW.minusSeconds(1));
		actedBy("01BETWEEN", LandlordPartyHistoryType.PHONE_RELEASED, party, NOW.plusSeconds(1));
		actedBy("01CHANGER", LandlordPartyHistoryType.CONTACT_CHANGED, party, NOW.plusSeconds(4));

		assertEquals(Map.of(marked, Set.of("01FIRST", "01BETWEEN"), markedAgain, Set.of("01THIRD")),
				tx(() -> parties.dropActorsByLead(party)));
		assertEquals(Map.of(takenBack, Set.of("01OTHER")), tx(() -> parties.dropActorsByLead(other)));
	}

	private void dropped(String actor, LandlordPartyId party, String leadId, Instant at) {
		run(() -> parties.recordHistory(new LandlordPartyHistoryEntry((long) SEQUENCE.incrementAndGet(), party,
				LandlordPartyHistoryType.LEAD_PHONE_DROPPED, actor, leadId, null, null, null, null, at)));
	}

	/** A change and a release alike; a recheck, a correction or another record's change says nothing. */
	@Test
	void lastContactChangeAt_changeOrRelease() {
		LandlordPartyId party = inserted(phone()).getId();
		assertEquals(Optional.empty(), tx(() -> parties.lastContactChangeAt(party)));

		actedBy("01ONE", LandlordPartyHistoryType.CONTACT_CHANGED, party, NOW);
		assertEquals(Optional.of(NOW), tx(() -> parties.lastContactChangeAt(party)));
		actedBy("01TWO", LandlordPartyHistoryType.PHONE_RELEASED, party, NOW.plusSeconds(1));
		actedBy("01THREE", LandlordPartyHistoryType.EVIDENCE_CORRECTED, party, NOW.plusSeconds(2));
		recorded(LandlordPartyHistoryType.CONTACT_KEPT, party, id("LEAD"), NOW.plusSeconds(2), LeadSender.LANDLORD);
		actedBy("01FOUR", LandlordPartyHistoryType.CONTACT_CHANGED, inserted(phone()).getId(), NOW.plusSeconds(3));
		assertEquals(Optional.of(NOW.plusSeconds(1)), tx(() -> parties.lastContactChangeAt(party)));
	}

	@Test
	void lastRecheckAt_acceptedOrKept() {
		for (LandlordPartyHistoryType finished : List.of(LandlordPartyHistoryType.CONTACT_ACCEPTED,
				LandlordPartyHistoryType.CONTACT_KEPT)) {
			LandlordPartyId party = inserted(phone()).getId();
			actedBy("01CHANGED", LandlordPartyHistoryType.CONTACT_CHANGED, party, NOW);
			recorded(LandlordPartyHistoryType.LEAD_SENT_BY_STAFF, party, id("LEAD"), NOW, null);
			assertEquals(Optional.empty(), tx(() -> parties.lastRecheckAt(party)), finished.name());

			recorded(finished, party, id("LEAD"), NOW.plusSeconds(2), LeadSender.LANDLORD);
			recorded(finished, party, id("LEAD"), NOW.plusSeconds(1), LeadSender.LANDLORD);

			assertEquals(Optional.of(NOW.plusSeconds(2)), tx(() -> parties.lastRecheckAt(party)), finished.name());
		}
	}

	/** Who changed, released or corrected since the mark, its own moment included; before it, or anything else, is not asked. */
	@Test
	void contactActorsSince_eachTypeFromTheMark() {
		LandlordPartyId party = inserted(phone()).getId();
		LandlordPartyId other = inserted(phone()).getId();
		Map<String, LandlordPartyHistoryType> asked = Map.of("01CHANGED", LandlordPartyHistoryType.CONTACT_CHANGED, "01RELEASED",
				LandlordPartyHistoryType.PHONE_RELEASED, "01CORRECTED", LandlordPartyHistoryType.EVIDENCE_CORRECTED);
		asked.forEach((actor, type) -> {
			actedBy(actor, type, party, NOW);
			actedBy(actor + "EARLY", type, party, NOW.minus(1, ChronoUnit.MICROS));
			actedBy(actor + "ELSEWHERE", type, other, NOW);
		});
		actedBy("01DROPPED", LandlordPartyHistoryType.LEAD_PHONE_DROPPED, party, NOW);

		assertEquals(asked.keySet(), tx(() -> parties.contactActorsSince(party, NOW)));
	}

	private void actedBy(String actor, LandlordPartyHistoryType type, LandlordPartyId party, Instant at) {
		boolean proof = type.needsProof();
		run(() -> parties.recordHistory(new LandlordPartyHistoryEntry((long) SEQUENCE.incrementAndGet(), party, type, actor,
				id("LEAD"), proof ? id("PROF") : null, type.needsBasis() ? "The landlord asked for it" : null, null, null, at)));
	}

	// ==================== one live record per phone ====================

	@Test
	void insertIfAbsent_phoneOfALiveRecord_changesNothing() {
		String phone = phone();
		LandlordParty first = inserted(phone);
		LandlordParty second = LandlordParty.create(LandlordPartyId.of(id("PRTY")), "Another Name", phone, CREATOR,
				NOW);

		assertFalse(tx(() -> parties.insertIfAbsent(second)));

		assertEquals(valuesOf(first), valuesOf(tx(() -> parties.findByPhone(phone)).orElseThrow()));
		assertEquals(Optional.empty(), tx(() -> parties.findById(second.getId())));
	}

	@Test
	void insertIfAbsent_phoneOfADiscardedRecord_inserts() {
		String phone = phone();
		discard(inserted(phone));
		LandlordParty second = party(phone);

		assertTrue(tx(() -> parties.insertIfAbsent(second)));

		assertEquals(second.getId(), tx(() -> parties.findByPhone(phone)).orElseThrow().getId());
	}

	@Test
	void findByPhone_discardedRecord_isNotFound() {
		String phone = phone();
		LandlordParty party = inserted(phone);
		assertEquals(party.getId(), tx(() -> parties.findByPhone(phone)).orElseThrow().getId());

		discard(party);

		assertEquals(Optional.empty(), tx(() -> parties.findByPhone(phone)));
	}

	@Test
	void findByPendingPhone_isNotFindByPhone() {
		String inUse = phone();
		String pending = phone();
		LandlordParty party = inserted(inUse);
		run(() -> parties.update(withPending(party, pending)));

		assertEquals(party.getId(), tx(() -> parties.findByPendingPhone(pending)).orElseThrow().getId());
		assertEquals(Optional.empty(), tx(() -> parties.findByPhone(pending)));
		assertEquals(party.getId(), tx(() -> parties.findByPhone(inUse)).orElseThrow().getId());
		assertEquals(Optional.empty(), tx(() -> parties.findByPendingPhone(inUse)));
	}

	/** The phone in use of another record, then the pending phone of another one: each has an index of its own. */
	@Test
	void update_phoneOfAnotherRecord_throwsPhoneTaken() {
		String inUse = phone();
		inserted(inUse);
		LandlordParty wantsPhone = inserted(phone());
		LandlordPhoneTakenException refused = assertThrows(LandlordPhoneTakenException.class,
				() -> run(() -> parties.update(withPhone(wantsPhone, inUse))));
		StringWriter trace = new StringWriter();
		refused.printStackTrace(new PrintWriter(trace));
		assertTrue(trace.toString().contains("uq_landlord_parties_phone"), "the driver's error is not in the trace");
		assertFalse(trace.toString().contains(inUse), "the trace shows the phone");

		String pending = phone();
		LandlordParty waiting = inserted(phone());
		run(() -> parties.update(withPending(waiting, pending)));
		LandlordParty wantsPending = inserted(phone());
		assertThrows(LandlordPhoneTakenException.class,
				() -> run(() -> parties.update(withPending(wantsPending, pending))));
	}

	/** Two people record the same new landlord at once: the second one waits, then finds the record of the first. */
	@Test
	void insertIfAbsent_samePhoneAtOnce_oneRecord() throws Exception {
		String phone = phone();
		LandlordParty first = party(phone);
		Race race = race(first, party(phone), false);

		assertTrue(race.firstStored());
		assertFalse(race.secondStored());
		assertEquals(Optional.of(first.getId()), race.foundBySecond());
		assertEquals(1, count("select count(*) from landlord_parties where phone = ?", phone));
	}

	@Test
	void insertIfAbsent_firstRollsBack_secondInserts() throws Exception {
		String phone = phone();
		LandlordParty second = party(phone);
		Race race = race(party(phone), second, true);

		assertTrue(race.firstStored());
		assertTrue(race.secondStored());
		assertEquals(Optional.of(second.getId()), race.foundBySecond());
		assertEquals(1, count("select count(*) from landlord_parties where phone = ?", phone));
	}

	// ==================== the lock of a record ====================

	/** The waiter has read the record before, so a kept entity would answer with the old value. */
	@Test
	void lockById_whileHeld_waitsAndReadsTheLatestRow() throws Exception {
		LandlordPartyId id = inserted(phone()).getId();
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try {
			Future<?> holder = executor.submit(() -> run(() -> {
				parties.lockById(id).orElseThrow();
				jdbc.update("update landlord_parties set stops = stops + 1 where id = ?", id.getValue());
				held.countDown();
				await(release);
			}));
			assertTrue(held.await(30, TimeUnit.SECONDS), "the holder never took the lock");
			Future<List<Integer>> waiter = executor.submit(() -> tx(() -> List.of(
					parties.findById(id).orElseThrow().getStops(), parties.lockById(id).orElseThrow().getStops())));
			awaitOneWaiter();
			release.countDown();

			holder.get(30, TimeUnit.SECONDS);
			assertEquals(List.of(0, 1), waiter.get(30, TimeUnit.SECONDS));
		} finally {
			release.countDown();
		}
	}

	/** A row that names the record needs only its key: FOR UPDATE would stop it, FOR NO KEY UPDATE does not. */
	@Test
	void lockById_whileHeld_doesNotStopAHistoryRow() throws Exception {
		LandlordPartyId id = inserted(phone()).getId();
		LandlordPartyHistoryEntry entry = entry(LandlordPartyHistoryType.LEAD_PHONE_DROPPED, id, NOW, null);
		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try {
			Future<?> holder = executor.submit(() -> run(() -> {
				parties.lockById(id).orElseThrow();
				held.countDown();
				await(release);
			}));
			assertTrue(held.await(30, TimeUnit.SECONDS), "the holder never took the lock");

			run(() -> {
				jdbc.execute("SET LOCAL lock_timeout = '1s'");
				parties.recordHistory(entry);
			});

			assertFalse(holder.isDone(), "the lock was gone before the row was written");
			assertEquals(List.of(entry), tx(() -> parties.findHistory(id)));
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		} finally {
			release.countDown();
		}
	}

	// ==================== helpers ====================

	private record Race(boolean firstStored, boolean secondStored, Optional<LandlordPartyId> foundBySecond) {
	}

	private record Second(boolean stored, Optional<LandlordPartyId> found) {
	}

	/** The first inserts and stays open, the second is proven to wait, and only then the first ends. */
	private Race race(LandlordParty first, LandlordParty second, boolean firstRollsBack) throws Exception {
		CountDownLatch inserted = new CountDownLatch(1);
		CountDownLatch finish = new CountDownLatch(1);
		try {
			Future<Boolean> one = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
				boolean stored = parties.insertIfAbsent(first);
				inserted.countDown();
				await(finish);
				if (firstRollsBack) {
					status.setRollbackOnly();
				}
				return stored;
			}));
			assertTrue(inserted.await(30, TimeUnit.SECONDS), "the first insert never ran");
			Future<Second> two = executor.submit(() -> tx(() -> new Second(parties.insertIfAbsent(second),
					parties.findByPhone(second.getPhone()).map(LandlordParty::getId))));
			awaitOneWaiter();
			finish.countDown();
			boolean firstStored = one.get(30, TimeUnit.SECONDS);
			Second answer = two.get(30, TimeUnit.SECONDS);
			return new Race(firstStored, answer.stored(), answer.found());
		} finally {
			finish.countDown();
		}
	}

	private void awaitOneWaiter() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			if (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock'"
					+ " and datname = current_database()") > 0) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError("the second transaction never waited on a lock");
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(60, TimeUnit.SECONDS)) {
				throw new IllegalStateException("the test never released the transaction");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	private LandlordParty inserted(String phone) {
		LandlordParty party = party(phone);
		assertTrue(tx(() -> parties.insertIfAbsent(party)));
		return party;
	}

	private static LandlordParty party(String phone) {
		return LandlordParty.create(LandlordPartyId.of(id("PRTY")), "Landlord One", phone, CREATOR, NOW);
	}

	private LandlordParty read(LandlordPartyId id) {
		return tx(() -> parties.findById(id)).orElseThrow();
	}

	private void discard(LandlordParty party) {
		run(() -> parties.update(LandlordParty.load(party.getId(), party.getFullName(), party.getPhone(),
				party.getState(), 0, null, null, null, null, CREATOR, CREATOR, CREATOR, null, null, NOW, null, 1L, NOW,
				NOW)));
	}

	private static LandlordParty withPhone(LandlordParty party, String phone) {
		return LandlordParty.load(party.getId(), party.getFullName(), phone, party.getState(), 0, null, null, null,
				null, CREATOR, CREATOR, CREATOR, null, null, null, null, 1L, NOW, NOW);
	}

	/** Verified, then changed: the new phone waits for a recheck. */
	private static LandlordParty withPending(LandlordParty party, String pendingPhone) {
		return LandlordParty.load(party.getId(), party.getFullName(), party.getPhone(), party.getState(), 0, NOW,
				NOW, null, pendingPhone, CREATOR, CREATOR, CREATOR, null, CREATOR, null, null, 1L, NOW, NOW);
	}

	/** An entry with exactly what its type needs. */
	private static LandlordPartyHistoryEntry entry(LandlordPartyHistoryType type, LandlordPartyId party, Instant at,
												   ContactCheck check) {
		return new LandlordPartyHistoryEntry((long) SEQUENCE.incrementAndGet(), party, type,
				type.needsActorAndLead() ? CREATOR : null, type.needsActorAndLead() ? id("LEAD") : null,
				type.needsProof() ? id("PROF") : null, type.needsBasis() ? "Called back" : null, check,
				type.needsWithdrawal() ? new WithdrawalReport(LocalDate.of(2026, 12, 22), WithdrawalChannel.PHONE_CALL,
						WithdrawalInformant.LANDLORD) : null, at);
	}

	private static List<Object> valuesOf(LandlordParty party) {
		return Arrays.asList(party.getId(), party.getFullName(), party.getPhone(), party.getState(), party.getStops(),
				party.getCheckedAt(), party.getRecheckSince(), party.getPendingName(), party.getPendingPhone(),
				party.getCreatedByUserId(), party.getNameByUserId(), party.getPhoneByUserId(),
				party.getPendingNameByUserId(), party.getPendingPhoneByUserId(), party.getDiscardedAt(),
				party.getForgottenAt(), party.getVersion(), party.getCreatedAt(), party.getUpdatedAt());
	}

	private int count(String sql, Object... arguments) {
		return jdbc.queryForObject(sql, Integer.class, arguments);
	}

	private void run(Runnable body) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> body.run());
	}

	private <T> T tx(Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	private static String phone() {
		return String.format("+8499%07d", SEQUENCE.incrementAndGet());
	}

	/** A fresh 26-character id. */
	private static String id(String kind) {
		return String.format("01%s%020d", kind, SEQUENCE.incrementAndGet());
	}
}
