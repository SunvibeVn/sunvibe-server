package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The system archive on E05's event over PostgreSQL (listing-publish US-9 AC-1; E06-S9 spec E06S9-D4, D5, D8, ST-5): the
 * consumer's use case, called by the test (the outbox worker is off in the test profile), stores a listing whose own
 * agreement was terminated, whatever the reason, as archived by the system with the state it left, cancels its Pending
 * revision, deletes its publication and fingerprint rows and appends one listing event; a second delivery archives
 * nothing more; the unit's other listings stay as they were. Needs Docker.
 */
class ListingAgreementEndArchiveApiPostgresTest extends ListingArchiveApiTestBase {

	@Override
	String phonePrefix() {
		return "0884";
	}

	/** ST-5: a termination for each reason (unit let, owner withdrew, Sunvibe), each archived by the system. */
	@Test
	void signalUnit_terminatedEachReason_archivedBySystem() throws Exception {
		record Termination(String name, TestUser caller, Map<String, Object> body) {
		}
		List<Termination> terminations = List.of(new Termination("unit let", sale, unitLet()),
				new Termination("owner withdrew", manager, ownerWithdrew()),
				new Termination("Sunvibe", manager, sunvibeTerminated("A dispute with the owner.")));
		Map<String, List<Object>> archived = new LinkedHashMap<>();
		for (Termination termination : terminations) {
			Drafting drafting = liveWithPending();
			String listingId = drafting.listingId();
			baseline(listingId);
			assertNotNull(fingerprintOf(listingId), termination.name());
			assertEquals(1, publicationRows(listingId), termination.name());
			Result answer = terminate(termination.caller(), drafting.chain().agreementId(), termination.body());
			assertEquals(204, answer.status(), answer.rawBody());

			signals.signalUnit(drafting.chain().unitId());

			Map<String, Object> row = archiveRow(listingId);
			archived.put(termination.name(), List.of(state(listingId), String.valueOf(row.get("reason_group")),
					String.valueOf(row.get("archived_by")), String.valueOf(row.get("note")),
					String.valueOf(row.get("state_before")), revisionStatuses(listingId), publicationRows(listingId),
					String.valueOf(fingerprintOf(listingId)), listingEventRows(listingId)));
			assertEquals(List.of("ARCHIVED", "AGREEMENT_ENDED", "null", "null", "PUBLISHED",
					List.of("1 LIVE", "2 CANCELLED"), 0, "null", List.of(eventRow(listingId))),
					archived.get(termination.name()), termination.name());
		}
		assertEquals(3, archived.size());
	}

	/** E06S9-D8 step (4): a repeated delivery archives nothing twice: one row, one history entry, one event. */
	@Test
	void signalUnit_deliveredTwice_archivesOnce() throws Exception {
		Drafting drafting = liveWithPending();
		String listingId = drafting.listingId();
		terminated(drafting);

		signals.signalUnit(drafting.chain().unitId());
		signals.signalUnit(drafting.chain().unitId());

		assertAll(
				() -> assertEquals(1, count("select count(*) from listing_archives where listing_id = ?", listingId)),
				() -> assertEquals(1, history(listingId).stream().filter(entry -> entry.startsWith("LISTING_ARCHIVED"))
						.count()),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)));
	}

	/**
	 * E06S9-D8: after the termination, a new agreement's listing on the unit and a listing whose agreement E05 does not
	 * know stay as they were; only the ended agreement's listing is archived.
	 */
	@Test
	void signalUnit_otherListingsOfUnit_untouched() throws Exception {
		Drafting drafting = liveWithPending();
		String unitId = drafting.chain().unitId();
		terminated(drafting);
		String newAgreement = newAgreementOnUnit(drafting);
		String newListing = newListing(sale, newAgreement);
		String unknown = listingBySql(unitId);
		String newBefore = stateAndVersion(newListing);
		String unknownBefore = stateAndVersion(unknown);

		signals.signalUnit(unitId);

		assertAll(
				() -> assertEquals("ARCHIVED", state(drafting.listingId())),
				() -> assertEquals(newBefore, stateAndVersion(newListing)),
				() -> assertNull(archiveRow(newListing)),
				() -> assertEquals(unknownBefore, stateAndVersion(unknown)),
				() -> assertNull(archiveRow(unknown)));
	}
}
