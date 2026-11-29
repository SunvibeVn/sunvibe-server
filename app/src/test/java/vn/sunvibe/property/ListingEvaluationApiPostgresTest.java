package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingSignalUseCase;

/**
 * The listing job on PostgreSQL (listing-publish E06-S7c spec E06S7c-D2 to D9; criteria LJ-1 to LJ-5, LJ-7 to LJ-9,
 * LJ-11): a change recorded in auth, acquisition or property, an agreement's end and a freshness deadline that no due
 * event carries each give one listing event at the next run and a stored verdict that hides the listing, and no second
 * one at the run after; a first run signals only the listings with a publication row; a listing command's new data version
 * is signalled; E05's signal clears the fingerprint so the next run signals again; a lease another run holds stops the
 * run. Each run is the use case's {@code runOnce()} (the job is off in the test profile). The class joins the context of
 * {@link ListingPublicReadApiTestBase}. Needs Docker. Pinned before listing-publish E06-S9 (spec section 8.1), which
 * keeps these tests as they are but for the edits its section 8.3 lists.
 */
class ListingEvaluationApiPostgresTest extends ListingPublicReadApiTestBase {

	@Autowired
	ListingEvaluationUseCase evaluation;

	@Autowired
	ListingSignalUseCase signals;

	@Override
	String phonePrefix() {
		return "0861";
	}

	/** Every run leaves its released lease row; the classes of this context share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	/** LJ-1: an owner's account lock in auth: one signal and a hidden verdict, none at the next run; eligible again, one. */
	@Test
	void run_ownerAccountLocked_oneSignalThenNone() throws Exception {
		Drafting live = liveListing();
		String listingId = live.listingId();
		long version = dataVersion(listingId);
		baseline(listingId);
		String owner = live.chain().owner().userId();
		String status = jdbc.queryForObject("select user_status from users where id = ?", String.class, owner);

		assertEquals(1, jdbc.update("update users set user_status = 'LOCK' where id = ?", owner));
		int whileLocked = publicRead(publicCodeOf(listingId)).status();
		evaluation.runOnce();
		List<String> afterLock = listingEventRows(listingId);
		String lockedVerdict = storedFingerprint(listingId);
		Instant evaluatedAt = evaluatedAt(listingId);
		evaluation.runOnce();
		List<String> afterNextRun = listingEventRows(listingId);
		Instant evaluatedAtAfterNextRun = evaluatedAt(listingId);
		eligibleAgain(owner, status);
		clearListingEventRows(listingId);
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(404, whileLocked, "the public read hides it"),
				() -> assertEquals(List.of(eventRow(listingId)), afterLock, "one signal, due now, the listing id only"),
				() -> assertEquals("false " + version, lockedVerdict),
				() -> assertEquals(afterLock, afterNextRun, "no second signal"),
				() -> assertEquals(evaluatedAt, evaluatedAtAfterNextRun, "the row left as it is"),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId), "eligible again: one signal"),
				() -> assertEquals("true " + version, storedFingerprint(listingId)));
	}

	/** LJ-2: the basis lead put on hold in acquisition: one signal, stored not visible. */
	@Test
	void run_basisLeadOnHold_oneSignal() throws Exception {
		Drafting live = liveListing();
		String listingId = live.listingId();
		long version = dataVersion(listingId);
		baseline(listingId);

		hold(live.chain().leadId());
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)),
				() -> assertEquals("false " + version, storedFingerprint(listingId)));
	}

	/** LJ-3: the unit OCCUPIED in property: one signal; a run: none; AVAILABLE again: one signal, visible. */
	@Test
	void run_unitOccupiedThenAvailable_signalEachWay() throws Exception {
		Drafting live = liveListing();
		String listingId = live.listingId();
		long version = dataVersion(listingId);
		baseline(listingId);

		unitAvailability(live.chain().unitId(), "OCCUPIED");
		evaluation.runOnce();
		List<String> occupied = listingEventRows(listingId);
		String occupiedVerdict = storedFingerprint(listingId);
		clearListingEventRows(listingId);
		evaluation.runOnce();
		List<String> unchanged = listingEventRows(listingId);
		unitAvailability(live.chain().unitId(), "AVAILABLE");
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(List.of(eventRow(listingId)), occupied),
				() -> assertEquals("false " + version, occupiedVerdict),
				() -> assertEquals(List.of(), unchanged, "nothing changed, no signal"),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)),
				() -> assertEquals("true " + version, storedFingerprint(listingId)));
	}

	/**
	 * LJ-4, E06S7c-D9 (S6-D12, SV-326 (1)): an agreement whose end has passed with no due event of E05 left for the unit:
	 * the job is the signal.
	 */
	@Test
	void run_agreementEndWithoutDueEvent_jobIsTheSignal() throws Exception {
		Drafting live = liveListing();
		String listingId = live.listingId();
		long version = dataVersion(listingId);
		baseline(listingId);
		String unitId = live.chain().unitId();

		jdbc.update("delete from outbox_events where event_type = 'brokerage.unit-advertising-changed' and"
				+ " aggregate_id = ? and status = 'PENDING'", unitId);
		movePeriod(live.chain().agreementId(), 1, today().minusDays(1).minusMonths(1), today().minusDays(1));
		int pendingForUnit = count("select count(*) from outbox_events where event_type ="
				+ " 'brokerage.unit-advertising-changed' and aggregate_id = ? and status = 'PENDING'", unitId);
		int publicAnswer = publicRead(publicCodeOf(listingId)).status();
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(0, pendingForUnit, "no due event of E05 for the unit"),
				() -> assertEquals(404, publicAnswer),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)),
				() -> assertEquals("false " + version, storedFingerprint(listingId)));
	}

	/** LJ-5, E06S7c-D9: a freshness deadline whose due event has no row: the job is the signal. */
	@Test
	void run_freshnessDeadlineWithoutDueEvent_jobIsTheSignal() throws Exception {
		String listingId = liveListing().listingId();
		long version = dataVersion(listingId);
		baseline(listingId);

		confirmedDaysAgo(listingId, 15);
		List<String> due = listingEventRows(listingId);
		int publicAnswer = publicRead(publicCodeOf(listingId)).status();
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(List.of(), due, "no listing row is due"),
				() -> assertEquals(404, publicAnswer),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)),
				() -> assertEquals("false " + version, storedFingerprint(listingId)));
	}

	/** LJ-7: the first run signals each listing with a publication row once; a Draft listing gets neither. */
	@Test
	void run_firstSight_oneSignalOnlyForListingsWithARow() throws Exception {
		String live = liveListing().listingId();
		String draft = listingInEffect().listingId();
		long version = dataVersion(live);
		clearListingEventRows(live);
		clearListingEventRows(draft);

		evaluation.runOnce();

		assertAll(
				() -> assertEquals(List.of(eventRow(live)), listingEventRows(live)),
				() -> assertEquals("true " + version, storedFingerprint(live)),
				() -> assertEquals(List.of(), listingEventRows(draft), "the Draft: no signal"),
				() -> assertEquals(null, storedFingerprint(draft), "the Draft: no fingerprint"));
	}

	/** LJ-8 (E06S7c-D4): a listing command moved the data version: one signal, then none. */
	@Test
	void run_listingCommandMovedVersion_oneSignal() throws Exception {
		String listingId = liveListing().listingId();
		long version = dataVersion(listingId);
		baseline(listingId);

		assertEquals(201, recordFreshness(sale, listingId, validRecord(version)).status());
		clearListingEventRows(listingId);
		evaluation.runOnce();
		List<String> moved = listingEventRows(listingId);
		String verdict = storedFingerprint(listingId);
		clearListingEventRows(listingId);
		evaluation.runOnce();

		assertAll(
				() -> assertEquals(List.of(eventRow(listingId)), moved),
				() -> assertEquals("true " + (version + 1), verdict),
				() -> assertEquals(List.of(), listingEventRows(listingId), "the next run: none"));
	}

	/**
	 * LJ-9 (E06S7c-D6): listing's consumer of E05's event clears the fingerprint of the unit's listing and signals it;
	 * the next run signals it again and stores it; a listing of another unit keeps its row and gets no event.
	 */
	@Test
	void run_afterE05Signal_signalsAgain() throws Exception {
		Drafting first = liveListing();
		String listing = first.listingId();
		String other = liveListing().listingId();
		long version = dataVersion(listing);
		long otherVersion = dataVersion(other);
		evaluation.runOnce();
		String baselineVerdicts = storedFingerprint(listing) + ", " + storedFingerprint(other);
		clearListingEventRows(listing);
		clearListingEventRows(other);

		signals.signalUnit(first.chain().unitId());
		String afterSignal = storedFingerprint(listing);
		List<String> signalled = listingEventRows(listing);
		clearListingEventRows(listing);
		evaluation.runOnce();

		assertAll(
				() -> assertEquals("true " + version + ", true " + otherVersion, baselineVerdicts, "the baseline"),
				() -> assertEquals(null, afterSignal, "the consumer removed the fingerprint"),
				() -> assertEquals(List.of(eventRow(listing)), signalled, "the consumer's own signal"),
				() -> assertEquals(List.of(eventRow(listing)), listingEventRows(listing), "the run signals again"),
				() -> assertEquals("true " + version, storedFingerprint(listing)),
				() -> assertEquals("true " + otherVersion, storedFingerprint(other), "the other unit's listing kept"),
				() -> assertEquals(List.of(), listingEventRows(other), "the other unit's listing: no event"));
	}

	/** LJ-11: another run holds the lease: the run writes no fingerprint and appends no event. */
	@Test
	void run_leaseHeldByAnother_doesNothing() throws Exception {
		String listingId = liveListing().listingId();
		clearListingEventRows(listingId);
		jdbc.update("INSERT INTO listing_evaluation_leases (name, lease_token, lease_until) VALUES ('LISTING_EVALUATION',"
				+ " ?, ?) ON CONFLICT (name) DO UPDATE SET lease_token = EXCLUDED.lease_token, lease_until ="
				+ " EXCLUDED.lease_until", "other-token-0000",
				Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(60)));

		evaluation.runOnce();

		assertAll(
				() -> assertEquals(null, storedFingerprint(listingId), "no fingerprint"),
				() -> assertEquals(List.of(), listingEventRows(listingId), "no event"));
	}

	/** One run, the listing stored visible at its data version, then its event rows cleared. */
	private void baseline(String listingId) {
		evaluation.runOnce();
		assertEquals("true " + dataVersion(listingId), storedFingerprint(listingId), "the baseline");
		clearListingEventRows(listingId);
	}

	/** The owner's status restored and its proof aligned, as ListingPublicRaceApiPostgresTest makes it eligible again. */
	private void eligibleAgain(String owner, String status) {
		assertEquals(1, jdbc.update("update users set user_status = ? where id = ?", status, owner));
		jdbc.update("update inventory_owner_proofs set sign_in_losses = (select sign_in_losses from users where id = ?)"
				+ " where user_id = ?", owner, owner);
	}

	/** The stored fingerprint as "visible version", or null when none is stored. */
	private String storedFingerprint(String listingId) {
		return jdbc.query("select visible, listing_row_version from listing_public_fingerprints where listing_id = ?",
				(row, n) -> row.getBoolean(1) + " " + row.getLong(2), listingId).stream().findFirst().orElse(null);
	}

	private Instant evaluatedAt(String listingId) {
		return jdbc.queryForObject("select evaluated_at from listing_public_fingerprints where listing_id = ?",
				Timestamp.class, listingId).toInstant();
	}
}
