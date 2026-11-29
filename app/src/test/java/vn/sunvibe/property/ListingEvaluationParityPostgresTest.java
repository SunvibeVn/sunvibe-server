package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;

/**
 * The listing job's verdict equals the public read's answer on PostgreSQL (listing-publish E06-S7c spec E06S7c-D3;
 * criterion LJ-6): for each condition in turn on one listing, applied and then undone, a run after each change and each
 * undo stores a verdict that equals "the public read answers 200", for that listing and for a second one whose conditions
 * hold throughout. The one condition whose undo is not assumed, the basis lead on hold, is applied last but one; the
 * agreement's end, which stores the listing archived (listing-publish E06-S9), comes after it. The class joins
 * the context of {@link ListingPublicReadApiTestBase}. Needs Docker. Pinned before listing-publish E06-S9 (spec section
 * 8.1), which keeps these tests as they are but for the edits its section 8.3 lists.
 */
class ListingEvaluationParityPostgresTest extends ListingPublicReadApiTestBase {

	@Autowired
	ListingEvaluationUseCase evaluation;

	@Override
	String phonePrefix() {
		return "0862";
	}

	/** Every run leaves its released lease row; the classes of this context share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	@Test
	void run_eachCondition_verdictEqualsPublicRead() throws Exception {
		String first = liveListing().listingId();
		Drafting second = liveListing();
		String listing = second.listingId();
		Chain chain = second.chain();
		String owner = chain.owner().userId();
		String status = jdbc.queryForObject("select user_status from users where id = ?", String.class, owner);
		List<String> verdicts = new ArrayList<>();
		List<String> mismatches = new ArrayList<>();
		evaluation.runOnce();
		check("baseline", first, listing, verdicts, mismatches);

		suspended(manager, chain.agreementId());
		check("suspended", first, listing, verdicts, mismatches);
		Result released = releaseSuspension(manager, chain.agreementId());
		assertEquals(204, released.status(), released.rawBody());
		check("released", first, listing, verdicts, mismatches);

		unitAvailability(chain.unitId(), "OCCUPIED");
		check("occupied", first, listing, verdicts, mismatches);
		unitAvailability(chain.unitId(), "AVAILABLE");
		check("available", first, listing, verdicts, mismatches);

		confirmedDaysAgo(listing, 15);
		check("confirmed 15 days ago", first, listing, verdicts, mismatches);
		confirmedDaysAgo(listing, 0);
		check("confirmed today", first, listing, verdicts, mismatches);

		assertEquals(1, jdbc.update("update users set user_status = 'LOCK' where id = ?", owner));
		check("owner locked", first, listing, verdicts, mismatches);
		assertEquals(1, jdbc.update("update users set user_status = ? where id = ?", status, owner));
		jdbc.update("update inventory_owner_proofs set sign_in_losses = (select sign_in_losses from users where id = ?)"
				+ " where user_id = ?", owner, owner);
		check("owner eligible again", first, listing, verdicts, mismatches);

		assertEquals(1, jdbc.update("update listings set state = 'PAUSED' where id = ?", listing));
		check("paused", first, listing, verdicts, mismatches);
		assertEquals(1, jdbc.update("update listings set state = 'PUBLISHED' where id = ?", listing));
		check("published", first, listing, verdicts, mismatches);

		assertEquals(201, recordFreshness(sale, listing, invalidRecord(dataVersion(listing))).status());
		check("invalid record", first, listing, verdicts, mismatches);
		assertEquals(201, recordFreshness(sale, listing, validRecord(dataVersion(listing))).status());
		check("valid record", first, listing, verdicts, mismatches);

		hold(chain.leadId());
		check("basis lead on hold", first, listing, verdicts, mismatches);

		// listing-publish E06-S9 spec E06S9-D9: an ended agreement's listing is stored archived by the run, which no later
		// step can undo, so this step comes last and is checked outside check(...)
		movePeriod(chain.agreementId(), 1, today().minusDays(1).minusMonths(1), today().minusDays(1));
		evaluation.runOnce();
		String endedState = state(listing);
		Boolean endedFingerprint = storedVisible(listing);
		int endedAnswer = publicRead(publicCodeOf(listing)).status();
		int firstAnswer = publicRead(publicCodeOf(first)).status();

		assertAll(
				() -> assertEquals(List.of(), mismatches, "every stored verdict equals the public read"),
				() -> assertEquals(List.of("baseline shown", "suspended hidden", "released shown",
						"occupied hidden", "available shown", "confirmed 15 days ago hidden",
						"confirmed today shown", "owner locked hidden", "owner eligible again shown", "paused hidden",
						"published shown", "invalid record hidden", "valid record shown", "basis lead on hold hidden"),
						verdicts, "the second listing's verdicts"),
				() -> assertEquals("ARCHIVED", endedState, "ended yesterday: the second listing stored archived"),
				() -> assertNull(endedFingerprint, "ended yesterday: no stored fingerprint"),
				() -> assertEquals(404, endedAnswer, "ended yesterday: the second listing's public read"),
				() -> assertEquals(200, firstAnswer, "ended yesterday: the first listing still shown"));
	}

	/**
	 * A run (but for the baseline, which ran), then for each listing its stored verdict against the public read: a
	 * difference is a mismatch; the second listing's verdict is kept, and the first listing must stay shown.
	 */
	private void check(String step, String first, String second, List<String> verdicts, List<String> mismatches)
			throws Exception {
		if (!step.equals("baseline")) {
			evaluation.runOnce();
		}
		for (String listingId : List.of(first, second)) {
			Boolean stored = storedVisible(listingId);
			boolean shown = publicRead(publicCodeOf(listingId)).status() == 200;
			if (stored == null || stored != shown) {
				mismatches.add(step + " " + (listingId.equals(first) ? "first" : "second") + " stored " + stored
						+ " public " + shown);
			}
			if (listingId.equals(first) && !shown) {
				mismatches.add(step + " first hidden");
			}
		}
		Boolean secondStored = storedVisible(second);
		verdicts.add(step + " " + (Boolean.TRUE.equals(secondStored) ? "shown" : "hidden"));
	}

	private Boolean storedVisible(String listingId) {
		return jdbc.query("select visible from listing_public_fingerprints where listing_id = ?",
				(row, n) -> row.getBoolean(1), listingId).stream().findFirst().orElse(null);
	}
}
