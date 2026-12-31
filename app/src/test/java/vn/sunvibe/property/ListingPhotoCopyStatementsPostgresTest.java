package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.listing.core.application.command.PutLiveCommand;
import vn.sunvibe.listing.core.application.query.ListingPublicCardView;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.query.ListingPublicPreviewView;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.application.query.ListingSitemapEntryView;
import vn.sunvibe.listing.core.application.query.ListingSitemapView;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicationCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicationQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingSitemapQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;

/**
 * What the public photos cost in statements (listing-publish E06-S14 spec 5.6; ADR-012 decision 2: a number that does not
 * grow with the data): photo publication is on, and each number is that of the class that counts the same call without a
 * photo, with what the photos add to it. Counted by {@link StatementCounter} around the use case alone, on the test's
 * thread. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class ListingPhotoCopyStatementsPostgresTest extends ListingPhotoCopyApiTestBase {

	@Autowired
	private StatementCounter counter;
	@Autowired
	private ListingSitemapQueryUseCase feed;
	@Autowired
	private ListingPublicationCommandUseCase publications;
	@Autowired
	private ListingPublicationQueryUseCase previews;
	@Autowired
	private ListingEvaluationUseCase evaluation;

	@Override
	String phonePrefix() {
		return "0386";
	}

	/** Every run of the listing job leaves its released lease row; the tests of this class share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("delete from listing_evaluation_leases");
	}

	/** The 33 of {@link ListingPublicReadStatementsPostgresTest} and the one read of the image rows, however many. */
	@Test
	void publicDetail_livePhotos_34() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "KITCHEN", "EXTERIOR");
		String code = codeOf(listing.listingId());
		AtomicReference<ListingPublicView> answer = new AtomicReference<>();

		long statements = counter.count(() -> answer.set(publicReads.publicListing(code)));

		assertEquals(3, answer.get().photos().size());
		assertEquals(34, statements);
	}

	/** Nothing to show, so nothing is read, whatever is still on record. */
	@Test
	void publicDetail_permissionOff_33() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM");
		setPhotoConsent(listing.chain(), false, false);
		String code = codeOf(listing.listingId());
		AtomicReference<ListingPublicView> answer = new AtomicReference<>();

		long statements = counter.count(() -> answer.set(publicReads.publicListing(code)));

		assertEquals(List.of(), answer.get().photos());
		assertEquals(33, statements);
	}

	/** As {@link ListingPublicListStatementsPostgresTest} counts it: a card shows no photo yet, so none is read. */
	@Test
	void publicList_livePhotos_32() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "EXTERIOR");
		AtomicReference<ListingPublicListView> page = new AtomicReference<>();

		long statements = counter.count(
				() -> page.set(publicReads.publicListings(ListingPublicListQuery.unfiltered(1))));

		assertEquals(List.of(codeOf(listing.listingId())),
				page.get().cards().stream().map(ListingPublicCardView::code).toList());
		assertEquals(32, statements);
	}

	/** As {@link ListingSitemapStatementsPostgresTest} counts it. */
	@Test
	void sitemap_livePhotos_30() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "EXTERIOR");
		AtomicReference<ListingSitemapView> answer = new AtomicReference<>();

		long statements = counter.count(() -> answer.set(feed.sitemapEntries(null)));

		assertEquals(List.of(codeOf(listing.listingId())),
				answer.get().entries().stream().map(ListingSitemapEntryView::code).toList());
		assertEquals(30, statements);
	}

	/**
	 * The 97 of {@link ListingPutLiveStatementsPostgresTest}, which counts the put live of a listing's first revision with
	 * two reads of its own inside the transaction, and the one insert of the image rows, however many. The rows wait there
	 * because this fixture takes the revision back and leaves its publication: no command does that.
	 */
	@Test
	void putLive_imageRowsLinkedAgain_98() throws Exception {
		PhotoListing withoutRows = liveWithPhotos("BEDROOM", "KITCHEN");
		PhotoListing withRows = publicPhotos("BEDROOM", "KITCHEN");
		List<String> shown = shownImages(withRows.listingId());

		long without = firstPutLiveAgain(withoutRows);
		long with = firstPutLiveAgain(withRows);

		assertEquals(shown, shownImages(withRows.listingId()));
		assertEquals(List.of(97L, 98L), List.of(without, with));
	}

	/** The same in the place of a revision that is live: whatever that costs, image rows add one statement. */
	@Test
	void putLive_inPlaceOfALiveRevision_oneMoreWithImageRows() throws Exception {
		PhotoListing withoutRows = liveWithPhotos("BEDROOM", "KITCHEN");
		PhotoListing withRows = publicPhotos("BEDROOM", "KITCHEN");
		List<String> shown = shownImages(withRows.listingId());

		long without = putLiveOfRevision2(withoutRows);
		long with = putLiveOfRevision2(withRows);

		assertEquals(shown, shownImages(withRows.listingId()));
		assertEquals(1, with - without);
	}

	/** The 57 of {@link ListingEvaluationStatementsPostgresTest}, and the write and the event of each changed listing. */
	@Test
	void evaluation_changedLabels_twoMorePerListing() throws Exception {
		PhotoListing first = liveWithPhotos("BEDROOM", "EXTERIOR");
		PhotoListing second = liveWithPhotos("BEDROOM", "EXTERIOR");
		evaluation.runOnce();
		long unchanged = counter.count(evaluation::runOnce);

		setPhotoConsent(first.chain(), true, false);
		setPhotoConsent(second.chain(), false, false);
		long changed = counter.count(evaluation::runOnce);

		assertEquals(List.of(57L, 57L + 2 * 2), List.of(unchanged, changed));
	}

	/** The photos are read, and E05 is not asked about the only one, which was marked "not used again". */
	@Test
	void preview_noPhotoThatCouldBeShown_10() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		bar(listing.photo(0), reviewer.userId());

		assertEquals(10, previewStatements(listing, 0));
	}

	/**
	 * Measured on the first green run (2026-12-31): E05's review of one agreement, {@code AdvertisingRightPort.review}, is
	 * 26 statements. The agreement with its versions, the versions' fees, their fee tiers (3); property's units, their
	 * mappings, the intakes by id, by lead and by property (5); the leads' assignees and the leads (2); survey's
	 * checklists, their evidence, its media and their variants (4); the suspensions and the owner's proofs (2); the
	 * properties, their owners, those owners' accounts and roles (4); the duplicate cases by property and by intake (2);
	 * for the owner's stops the properties, everybody related to them, their accounts and roles (4).
	 */
	@Test
	void preview_onePhoto_10AndTheReview() throws Exception {
		assertEquals(10 + 26, previewStatements(liveWithPhotos("BEDROOM"), 1));
	}

	private long previewStatements(PhotoListing listing, int photos) {
		AtomicReference<ListingPublicPreviewView> answer = new AtomicReference<>();
		long statements = counter.count(() -> answer.set(previews.publicPreview(listing.listingId(), 1, saleViewer())));
		assertEquals(photos, answer.get().photos().size());
		return statements;
	}

	/** Revision 1 approved and not yet live again, its publication as it was; the Sale's put live is counted. */
	private long firstPutLiveAgain(PhotoListing listing) {
		String listingId = listing.listingId();
		assertEquals(1, jdbc.update("update listing_revisions set status = 'APPROVED', went_live_at = null"
				+ " where listing_id = ?", listingId));
		assertEquals(1, jdbc.update("update listings set state = 'UNPUBLISHED' where id = ?", listingId));
		PutLiveCommand command = new PutLiveCommand(listingId, 1, dataVersion(listingId));

		long statements = counter.count(() -> withinTransactionOf(() -> publications.putLive(command, saleViewer()),
				() -> dataVersion(listingId), () -> dataVersion(listingId)));

		assertEquals("LIVE", revisionStatus(listingId, 1));
		return statements;
	}

	/** Revision 2, a copy of the live one, is approved while the unit is let; the Sale's put live is counted. */
	private long putLiveOfRevision2(PhotoListing listing) throws Exception {
		String listingId = listing.listingId();
		copied(listingId);
		submitRevision(listingId, 2);
		setAvailability(listing, "OCCUPIED");
		approved(listingId, 2);
		assertEquals("APPROVED", revisionStatus(listingId, 2));
		setAvailability(listing, "AVAILABLE");
		PutLiveCommand command = new PutLiveCommand(listingId, 2, dataVersion(listingId));

		long statements = counter.count(() -> publications.putLive(command, saleViewer()));

		assertEquals("LIVE", revisionStatus(listingId, 2));
		return statements;
	}

	private ListingViewer saleViewer() {
		return new ListingViewer(sale.userId(), Set.of("ROLE_SALE"));
	}
}
