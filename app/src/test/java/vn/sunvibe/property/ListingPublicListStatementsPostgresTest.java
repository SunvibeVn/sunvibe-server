package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.query.ListingPublicCardView;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

/**
 * The statements of the public list on PostgreSQL (listing-search E07-S13 spec E07S13-D10; ADR-012 decision 2: a number
 * that does not grow with the data): counted by {@link StatementCounter} around the use case alone on the test thread
 * (it counts the calling thread only, so not over HTTP). The candidates, each chunk's display facts and the page's
 * publications are set reads; only the catalog's ward read grows, once per distinct ward code of the page. Visible
 * listings are made with the steps of {@link ListingPublicReadStatementsPostgresTest}, whose imports and properties
 * this class has, so the classes share one context. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class ListingPublicListStatementsPostgresTest extends ListingPublicationApiTestBase {

	/**
	 * E07S13-D10: the count of page 1 with one visible listing, measured on the first green run (2026-12-05). SV-362:
	 * property's read of the units once a chunk instead of twice, 19 statements less.
	 */
	private static final long MEASURED_LIST = 32;

	@Autowired
	private StatementCounter counter;

	@Autowired
	private ListingPublicQueryUseCase publicReads;

	@Override
	String phonePrefix() {
		return "0993";
	}

	/** E07S13-D10: page 1 with one visible listing runs the measured statements. */
	@Test
	void publicListings_oneVisible_measuredCount() throws Exception {
		String code = visible();

		ListingPublicListView[] page = new ListingPublicListView[1];
		long statements = counter.count(
				() -> page[0] = publicReads.publicListings(ListingPublicListQuery.unfiltered(1)));

		assertEquals(List.of(code), codesOf(page[0]));
		assertEquals(MEASURED_LIST, statements);
	}

	/**
	 * listing-search E07-S8 spec 5.2, E07S8-D9 (ADR-012 decision 2): the place filters and a rent order add no statement:
	 * page 1 with one visible listing, asked by its own province and ward in the rent descending order, runs the
	 * statements {@link #publicListings_oneVisible_measuredCount} measures. E07-S9 spec 5.1 (E07S9-D1): nor does a rent
	 * range around its own rent.
	 */
	@Test
	void publicListings_filteredRentOrder_sameMeasuredCount() throws Exception {
		String code = visible();
		String province = jdbc.queryForObject("select province_code from listing_publications where code = ?",
				String.class, code);
		String ward = jdbc.queryForObject("select ward_code from listing_publications where code = ?", String.class,
				code);
		Long rent = jdbc.queryForObject("select monthly_rent from listing_publications where code = ?", Long.class, code);
		ListingPublicListQuery query = new ListingPublicListQuery(1, province, List.of(ward), null, null,
				PublicListOrder.RENT_DESC);
		ListingPublicListQuery withRents = new ListingPublicListQuery(1, province, List.of(ward), rent, rent,
				PublicListOrder.RENT_DESC);

		ListingPublicListView[] page = new ListingPublicListView[2];
		long statements = counter.count(() -> page[0] = publicReads.publicListings(query));
		long statementsWithRents = counter.count(() -> page[1] = publicReads.publicListings(withRents));

		assertEquals(List.of(code), codesOf(page[0]));
		assertEquals(MEASURED_LIST, statements);
		assertEquals(List.of(code), codesOf(page[1]));
		assertEquals(MEASURED_LIST, statementsWithRents);
	}

	/**
	 * E07S13-D10: three visible listings run as many statements as one, plus two for each further distinct ward code of
	 * the page's cards (the catalog's read of one ward), read by SQL from {@code listing_publications}.
	 */
	@Test
	void publicListings_moreVisible_twoMorePerDistinctWard() throws Exception {
		visible();
		ListingPublicListView[] page = new ListingPublicListView[1];
		long withOne = counter.count(
				() -> page[0] = publicReads.publicListings(ListingPublicListQuery.unfiltered(1)));
		long wardsOfOne = distinctWards(codesOf(page[0]));
		visible();
		visible();

		long withThree = counter.count(
				() -> page[0] = publicReads.publicListings(ListingPublicListQuery.unfiltered(1)));
		long wardsOfThree = distinctWards(codesOf(page[0]));

		assertEquals(List.of(3, 2 * (wardsOfThree - wardsOfOne)),
				List.of(page[0].cards().size(), withThree - withOne));
	}

	private static List<String> codesOf(ListingPublicListView page) {
		return page.cards().stream().map(ListingPublicCardView::code).toList();
	}

	/** The distinct ward codes the publications of these codes record. */
	private long distinctWards(List<String> codes) {
		String marks = String.join(", ", Collections.nCopies(codes.size(), "?"));
		return jdbc.queryForObject("select count(distinct ward_code) from listing_publications where code in (" + marks
				+ ")", Long.class, new ArrayList<Object>(codes).toArray());
	}

	/**
	 * A visible listing: revision 1 submitted over HTTP, then the steps of
	 * {@code ListingPublicReadStatementsPostgresTest.visibleWithFees} (approved while the unit is occupied, a valid
	 * confirmation recorded, put live by the Sale). Answers its code.
	 */
	private String visible() throws Exception {
		Drafting drafting = listingInEffect();
		String listingId = drafting.listingId();
		submitted(drafting);
		unitAvailability(drafting.chain().unitId(), "OCCUPIED");
		Result recorded = recordFreshness(sale, listingId, validRecord(dataVersion(listingId)));
		assertEquals(201, recorded.status(), recorded.rawBody());
		decided(reviewer, listingId, "1", approval(dataVersion(listingId)));
		assertEquals("APPROVED", revisionStatus(listingId, 1));
		unitAvailability(drafting.chain().unitId(), "AVAILABLE");
		putLiveOk(listingId);
		return jdbc.queryForObject("select code from listings where id = ?", String.class, listingId);
	}
}
