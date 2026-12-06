package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingSignalUseCase;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;

/**
 * What the archive and takedown-mark API tests of listing-publish E06-S9 share (plan E06S9-P7):
 * {@link ListingStopApiTestBase} (unchanged, with its context, its stop calls, its fixtures and its chain of bases), the
 * archive, archive read, mark and earlier-listing calls over HTTP and the archive body, the archive and handling rows,
 * the stored fingerprint, the job's baseline, E05's consumer and job use cases, and the fixtures: a live listing with a
 * Pending revision, a new agreement on the unit of a chain, an agreement ended yesterday, E05's pending rows of a unit
 * deleted, a listing whose agreement E05 does not know, and a listing written by SQL. Each listing or unit this base
 * writes outside the chain's agreements it deletes after the test, children first, so the cleanup of
 * {@link ListingApiTestBase} (which deletes by agreement) is not needed for them. It adds no annotation, so its subclasses
 * keep the context of the public read tests. Needs Docker.
 */
abstract class ListingArchiveApiTestBase extends ListingStopApiTestBase {

	static final String ARCHIVE_NOTE = "Căn đã cho thuê qua người quen.";

	@Autowired
	ListingEvaluationUseCase evaluation;

	@Autowired
	ListingSignalUseCase signals;

	/** Listings this base wrote by SQL or re-pointed to an unknown agreement; deleted after each test. */
	private final List<String> sqlListings = new ArrayList<>();

	/** Units this base wrote by SQL; deleted after their listings. */
	private final List<String> sqlUnits = new ArrayList<>();

	/** The rows of what this base wrote outside the chain's agreements, children first; runs before the bases' cleanup. */
	@AfterEach
	void deleteArchiveFixtures() {
		for (String listingId : sqlListings) {
			jdbc.update("delete from outbox_events where aggregate_type = 'listing' and aggregate_id = ?", listingId);
			jdbc.update("delete from listing_history where listing_id = ?", listingId);
			jdbc.update("delete from listing_revisions where listing_id = ?", listingId);
			jdbc.update("delete from listings where id = ?", listingId);
		}
		sqlListings.clear();
		for (String unitId : sqlUnits) {
			jdbc.update("delete from units where id = ?", unitId);
		}
		sqlUnits.clear();
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	// ==================== the calls over HTTP ====================

	Result archive(TestUser caller, String listingId, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/archive", body);
	}

	Result archiveRead(TestUser caller, String listingId) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/archive");
	}

	Result marks(TestUser caller, String listingId) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/takedown-marks");
	}

	Result earlierListings(TestUser caller, String listingId) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/earlier-listings");
	}

	/** A null is left out of the body, so a test can send a body without that property. */
	static Map<String, Object> archiveBody(Object dataVersion, Object reasonGroup, Object note) {
		Map<String, Object> body = new LinkedHashMap<>();
		if (dataVersion != null) {
			body.put("dataVersion", dataVersion);
		}
		if (reasonGroup != null) {
			body.put("reasonGroup", reasonGroup);
		}
		if (note != null) {
			body.put("note", note);
		}
		return body;
	}

	// ==================== the records ====================

	/** The listing's archive row as its columns, or null. */
	Map<String, Object> archiveRow(String listingId) {
		List<Map<String, Object>> rows = jdbc.queryForList("select * from listing_archives where listing_id = ?",
				listingId);
		return rows.isEmpty() ? null : rows.getFirst();
	}

	/** The handling rows an approval of the listing wrote, by takedown id, as their columns. */
	List<Map<String, Object>> handlingRows(String listingId) {
		return jdbc.queryForList("select * from listing_takedown_handlings where listing_id = ? order by takedown_id",
				listingId);
	}

	/** The stored public fingerprint as "visible version", or null when none is stored. */
	String fingerprintOf(String listingId) {
		return jdbc.query("select visible, listing_row_version from listing_public_fingerprints where listing_id = ?",
				(row, n) -> row.getBoolean(1) + " " + row.getLong(2), listingId).stream().findFirst().orElse(null);
	}

	/** The listing's revisions as "number status", by number. */
	List<String> revisionStatuses(String listingId) {
		return jdbc.queryForList("select revision_no || ' ' || status from listing_revisions where listing_id = ?"
				+ " order by revision_no", String.class, listingId);
	}

	// ==================== nothing archived ====================

	/**
	 * What a refused archive must leave as it is: the listing's state and version, its revisions' status, its publication
	 * and fingerprint rows, its archive row, its history and its outbox rows.
	 */
	record ArchiveRows(String listing, List<String> revisions, List<Map<String, Object>> publications,
			String fingerprint, Map<String, Object> archive, List<String> history, List<String> outbox) {
	}

	ArchiveRows archiveRows(String listingId) {
		return new ArchiveRows(stateAndVersion(listingId), revisionStatuses(listingId),
				jdbc.queryForList("select listing_id, row_version, went_live_at from listing_publications"
						+ " where listing_id = ?", listingId),
				fingerprintOf(listingId), archiveRow(listingId), history(listingId), listingEventRows(listingId));
	}

	void assertNothingArchived(ArchiveRows before, String listingId) {
		assertEquals(before, archiveRows(listingId));
	}

	// ==================== the fixtures ====================

	/** One run of the listing job: the listing stored visible at its data version, then its event rows cleared. */
	void baseline(String listingId) {
		evaluation.runOnce();
		assertEquals("true " + dataVersion(listingId), fingerprintOf(listingId), "the baseline");
		clearListingEventRows(listingId);
	}

	/** A live listing whose revision 2 its Sale submitted: Pending review beside the Live revision 1. */
	Drafting liveWithPending() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		Result started = startRevision(sale, listingId, dataVersion(listingId));
		assertEquals(201, started.status(), started.rawBody());
		Result saved = saveContent(sale, listingId, "2", completeContentBody(dataVersion(listingId)));
		assertEquals(200, saved.status(), saved.rawBody());
		Result captured = captureTerms(sale, listingId, "2", dataVersion(listingId), "IN_EFFECT");
		assertEquals(200, captured.status(), captured.rawBody());
		Result submitted = submit(sale, listingId, "2", dataVersion(listingId));
		assertEquals(200, submitted.status(), submitted.rawBody());
		assertEquals("PENDING_REVIEW", revisionStatus(listingId, 2));
		clearListingEventRows(listingId);
		return drafting;
	}

	/**
	 * A new agreement on the chain's lead and unit, created by the Sale, saved complete, sent, confirmed by the owner and
	 * activated in effect from today, as {@link #activated} builds the first; its id.
	 */
	String newAgreementOnUnit(Drafting old) throws Exception {
		String agreementId = create(sale, old.chain().leadId(), old.chain().unitId());
		saveComplete(agreementId, today(), today().plusMonths(6));
		send(agreementId);
		confirm(old.chain().owner(), agreementId, 1);
		Result answer = activate(admin, agreementId);
		assertEquals(204, answer.status(), answer.rawBody());
		return agreementId;
	}

	/** The listing's agreement made to end yesterday, so E05 answers it ended from the start of today. */
	void expiredYesterday(Drafting drafting) {
		movePeriod(drafting.chain().agreementId(), 1, today().minusDays(1).minusMonths(1), today().minusDays(1));
	}

	/** E05's pending rows of the unit's event deleted, so only the job can find what the end changed. */
	void withoutPendingAdvertisingRows(String unitId) {
		jdbc.update("delete from outbox_events where event_type = 'brokerage.unit-advertising-changed' and"
				+ " aggregate_id = ? and status = 'PENDING'", unitId);
	}

	/**
	 * The listing's agreement id set by SQL to a new id E05 does not know, so the standings read answers none for it
	 * (listing holds no foreign key to another module, ADR-009); the base deletes the listing after the test.
	 */
	void withoutStanding(String listingId) {
		assertEquals(1, jdbc.update("update listings set agreement_id = ? where id = ?", ids.generateId(), listingId));
		sqlListings.add(listingId);
	}

	/** A listing of the unit written by SQL, Unpublished, under an agreement E05 does not know; its id. */
	String listingBySql(String unitId) {
		String id = ids.generateId();
		Timestamp at = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
		jdbc.update("insert into listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at, row_version) values (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?, 0)",
				id, ListingCode.draw(new SecureRandom()).value(), unitId, ids.generateId(), sale.userId(), at, at);
		sqlListings.add(id);
		return id;
	}

	/**
	 * A second unit of the chain's property, a {@code units} row by SQL (property's read answers every known unit); the
	 * base deletes it after the test, after its listings.
	 */
	String otherUnitOfProperty(Drafting drafting) {
		String unitId = unit(drafting.chain().propertyId(), "U" + unitId().substring(20), "AVAILABLE");
		sqlUnits.add(unitId);
		return unitId;
	}

	/**
	 * An open urgent unpublish of the listing by the actor, a {@code listing_takedowns} row by SQL that left Published,
	 * and the listing row stored as urgently unpublished; its id.
	 */
	String takedownBySql(String listingId, TestUser actor, String note) {
		String id = ids.generateId();
		jdbc.update("insert into listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before) values (?, ?, 'SERIOUS_DATA_ERROR', ?, ?, ?, 'PUBLISHED')", id, listingId, note,
				actor.userId(), Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS)));
		jdbc.update("update listings set state = 'URGENTLY_UNPUBLISHED' where id = ?", listingId);
		return id;
	}

	/**
	 * A listing urgently unpublished from Published by the manager, then archived by its assigned Sale: an open mark of
	 * every later listing of its unit and mode; its drafting (its agreement stays unfinished, ST-4).
	 */
	Drafting markedEarlier() throws Exception {
		Drafting old = takenDownFrom("PUBLISHED");
		ok(archive(sale, old.listingId(), archiveBody(versionOf(old.listingId()), "OTHER", null)));
		return old;
	}

	/** A new listing on the agreement given, its Draft revision 1 completed and submitted: Pending review; its id. */
	String pendingOn(String agreementId) throws Exception {
		String listingId = newListing(sale, agreementId);
		ok(saveContent(sale, listingId, "1", completeContentBody(versionOf(listingId))));
		ok(captureTerms(sale, listingId, "1", versionOf(listingId), "IN_EFFECT"));
		ok(submit(sale, listingId, "1", versionOf(listingId)));
		return listingId;
	}

	/** An approval body with the handling note given (left out when null). */
	static Map<String, Object> approvalHandling(long dataVersion, String handlingNoteOrNull) {
		Map<String, Object> body = new LinkedHashMap<>(approval(dataVersion));
		if (handlingNoteOrNull != null) {
			body.put("handlingNote", handlingNoteOrNull);
		}
		return body;
	}

	/** The revisions table held ACCESS EXCLUSIVE: every reader of a working set waits at its revisions statement. */
	Hold holdListingRevisions() throws Exception {
		return new Hold(() -> jdbc.execute("lock table listing_revisions in access exclusive mode"));
	}

	/** The history table held in SHARE mode: a listing writer waits at its history insert, its guarded update done. */
	Hold holdListingHistory() throws Exception {
		return new Hold(() -> jdbc.execute("lock table listing_history in share mode"));
	}

	/** The display name auth answers for the user, its full name. */
	String displayNameOf(TestUser user) {
		return jdbc.queryForObject("select full_name from users where id = ?", String.class, user.userId());
	}

	private String unitId() {
		return ids.generateId();
	}

	/** The listing row's state and data version, "state version". */
	String stateAndVersion(String listingId) {
		return jdbc.queryForObject("select state || ' ' || row_version from listings where id = ?", String.class,
				listingId);
	}
}
