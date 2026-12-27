package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.listing.core.application.query.ListingCodeLookupView;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.query.ListingPublicationView;
import vn.sunvibe.listing.core.application.usecase.ListingCodeLookupQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingListQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicationQueryUseCase;

/**
 * The statements of the staff reads that evaluate a listing, on PostgreSQL (listing-publish E06-S16a, E06S6-D11;
 * listing-detail E07-S15b; ADR-012 decision 2: a number that does not grow with the data; SV-362): counted by {@link StatementCounter} around the use case alone on the test thread, asked by the
 * assigned Sale. Its imports and properties are those of {@link ListingPublicReadStatementsPostgresTest}, so the classes
 * share one context. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class ListingStaffReadStatementsPostgresTest extends ListingPublicationApiTestBase {

	/**
	 * The counts for one shown listing, measured on 2026-12-28 with property's read of the units once a look (SV-362); 19
	 * more each with two reads.
	 */
	private static final long MEASURED_LIST = 34;
	private static final long MEASURED_LOOKUP = 39;
	private static final long MEASURED_PUBLICATION = 38;

	@Autowired
	private StatementCounter counter;

	@Autowired
	private ListingListQueryUseCase list;

	@Autowired
	private ListingCodeLookupQueryUseCase lookups;

	@Autowired
	private ListingPublicationQueryUseCase publications;

	@Override
	String phonePrefix() {
		return "0795";
	}

	/** One shown listing: each read answers it as shown and runs the measured statements. */
	@Test
	void staffReads_oneShownListing_measuredCounts() throws Exception {
		String listingId = live();
		String code = jdbc.queryForObject("select code from listings where id = ?", String.class, listingId);
		ListingListView[] page = new ListingListView[1];
		ListingCodeLookupView[] lookup = new ListingCodeLookupView[1];
		ListingPublicationView[] publication = new ListingPublicationView[1];

		long listed = counter.count(() -> page[0] = list.listings(unfiltered(), saleViewer()));
		long lookedUp = counter.count(() -> lookup[0] = lookups.lookup(code, saleViewer()));
		long read = counter.count(() -> publication[0] = publications.publication(listingId, saleViewer()));

		assertAll(
				() -> assertEquals(1, page[0].items().size()),
				() -> assertEquals(true, page[0].items().getFirst().visible()),
				() -> assertEquals(true, lookup[0].foundOrNull().visible()),
				() -> assertEquals(true, publication[0].liveOrNull().display().holds()),
				() -> assertEquals(MEASURED_LIST, listed, "the internal list"),
				() -> assertEquals(MEASURED_LOOKUP, lookedUp, "the code lookup"),
				() -> assertEquals(MEASURED_PUBLICATION, read, "the publication read"));
	}

	/** ADR-012 decision 2: a list of three listings runs as many statements as a list of one. */
	@Test
	void staffList_threeListings_sameAsOne() throws Exception {
		live();
		live();
		live();
		ListingListView[] page = new ListingListView[1];

		long listed = counter.count(() -> page[0] = list.listings(unfiltered(), saleViewer()));

		assertEquals(3, page[0].items().size());
		assertEquals(MEASURED_LIST, listed);
	}

	private static ListingListQuery unfiltered() {
		return new ListingListQuery(null, null, null, null, null, null, null, null);
	}

	/** A shown listing, as {@code ListingEvaluationStatementsPostgresTest.live} makes one. */
	private String live() throws Exception {
		String listingId = waitingApproval().listingId();
		putLiveOk(listingId);
		return listingId;
	}
}
