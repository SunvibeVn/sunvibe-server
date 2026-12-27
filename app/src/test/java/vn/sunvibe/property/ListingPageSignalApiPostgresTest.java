package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageSignalUseCase;

/**
 * What the page signal is told about one real listing after each command that shows or hides it (listing-detail E07-S4
 * spec E07S4-D2, D3): shown or hidden by the public read's own rule, and while hidden the URL words the public answer
 * had, although a pause, a takedown and an archive delete the publication row they came from. The commands go over HTTP,
 * the use case is read as the outbox consumer reads it, without a transaction. Needs Docker.
 */
class ListingPageSignalApiPostgresTest extends ListingArchiveApiTestBase {

	@Autowired
	private ListingPageSignalUseCase pages;

	@Override
	String phonePrefix() {
		return "0824";
	}

	@Test
	void facts_throughStopsAndReturns_shownOrHiddenWithTheSameWords() throws Exception {
		Drafting drafting = waitingApproval();
		String listingId = drafting.listingId();
		List<String> found = new ArrayList<>();
		found.add("never live " + facts(listingId));
		putLiveOk(listingId);
		String words = urlWordsOf(listingId);
		found.add("put live " + facts(listingId));
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OWNER_DEFERRAL", STOP_NOTE)));
		found.add("paused " + facts(listingId));
		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));
		found.add("resumed " + facts(listingId));
		assertEquals(201, recordFreshness(sale, listingId, invalidRecord(versionOf(listingId))).status());
		found.add("not available " + facts(listingId));
		assertEquals(201, recordFreshness(sale, listingId, validRecord(versionOf(listingId))).status());
		found.add("confirmed " + facts(listingId));
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		found.add("taken down " + facts(listingId));
		ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));
		found.add("reinstated " + facts(listingId));
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null)));
		found.add("archived " + facts(listingId));

		String hidden = "hidden " + words;
		assertEquals(List.of("never live no page", "put live shown", "paused " + hidden, "resumed shown",
				"not available " + hidden, "confirmed shown", "taken down " + hidden, "reinstated shown",
				"archived " + hidden), found);
		assertEquals("nha-nguyen-can-1-phong-ngu-phuong-hai-chau", words);
		assertEquals(Optional.of(publicCodeOf(listingId)), pages.pageCode(listingId));
	}

	@Test
	void facts_deadlinePassedOrAgreementEnded_hiddenWithTheSameWords() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		String words = urlWordsOf(listingId);

		List<String> found = new ArrayList<>();
		confirmedDaysAgo(listingId, 15);
		found.add("deadline passed " + facts(listingId));
		confirmedDaysAgo(listingId, 0);
		found.add("in time " + facts(listingId));
		expiredYesterday(drafting);
		found.add("agreement ended " + facts(listingId));

		assertEquals(List.of("deadline passed hidden " + words, "in time shown", "agreement ended hidden " + words), found);
	}

	/** S4-AC-7: an archived listing stays hidden, at its own code, while its unit has a new shown one. */
	@Test
	void archivedListing_unitHasANewListing_oldOneStaysHidden() throws Exception {
		Drafting drafting = liveListing();
		String old = drafting.listingId();
		String words = urlWordsOf(old);
		ok(archive(sale, old, archiveBody(versionOf(old), "OTHER", null)));

		String next = pendingOn(drafting.chain().agreementId());
		assertEquals(201, recordFreshness(sale, next, validRecord(versionOf(next))).status());
		decided(reviewer, next, "1", approval(versionOf(next)));

		assertEquals(List.of("hidden " + words, "shown"), List.of(facts(old), facts(next)));
		assertNotEquals(pages.pageCode(old), pages.pageCode(next));
	}

	private String facts(String listingId) {
		ListingPageFacts facts = pages.pageFacts(listingId);
		if (facts.shown()) {
			return "shown";
		}
		return facts.hiddenOnceLive() ? "hidden " + facts.hiddenUrlWordsOrNull() : "no page";
	}

	private String urlWordsOf(String listingId) throws Exception {
		Result answer = publicRead(publicCodeOf(listingId));
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body().path("urlWords").asString();
	}
}
