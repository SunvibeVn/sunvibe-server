package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.query.ListingSitemapEntryView;
import vn.sunvibe.listing.core.application.query.ListingSitemapView;
import vn.sunvibe.listing.core.application.usecase.ListingSitemapQueryUseCase;

/**
 * The statements of the sitemap feed on PostgreSQL (listing-detail E07-S4 spec E07S4-D8; ADR-012 decision 2: a number
 * that does not grow with the data): counted by {@link StatementCounter} around the use case alone on the test thread, as
 * {@link ListingPublicListStatementsPostgresTest} counts the list's. Within one chunk neither a shown nor a hidden
 * listing adds a statement; only the catalog's read of each distinct ward of the entries does. Visible listings are made
 * with that class's steps; the imports and properties are the same, so the classes share one context. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class ListingSitemapStatementsPostgresTest extends ListingPublicationApiTestBase {

	/**
	 * The count of an answer with one shown listing, measured on the first green run (2026-12-26). SV-362: property's read
	 * of the units once a chunk instead of twice, 19 statements less.
	 */
	private static final long MEASURED_FEED = 30;

	@Autowired
	private StatementCounter counter;

	@Autowired
	private ListingSitemapQueryUseCase feed;

	@Override
	String phonePrefix() {
		return "0822";
	}

	@Test
	void sitemapEntries_oneShown_measuredCount() throws Exception {
		String code = codeOf(visible());

		ListingSitemapView[] answer = new ListingSitemapView[1];
		long statements = counter.count(() -> answer[0] = feed.sitemapEntries(null));

		assertEquals(List.of(code), codesOf(answer[0]));
		assertEquals(MEASURED_FEED, statements);
	}

	@Test
	void sitemapEntries_threeShownTwoHiddenOneWard_sameCount() throws Exception {
		List<String> shown = List.of(visible(), visible(), visible());
		for (int index = 0; index < 2; index++) {
			unitAvailability(unitOf(visible()), "OCCUPIED");
		}

		ListingSitemapView[] answer = new ListingSitemapView[1];
		long statements = counter.count(() -> answer[0] = feed.sitemapEntries(null));

		assertEquals(shown.stream().map(this::codeOf).sorted().toList(), codesOf(answer[0]));
		assertEquals(1, answer[0].entries().stream().map(ListingSitemapEntryView::wardCodeOrNull).distinct().count());
		assertEquals(MEASURED_FEED, statements);
	}

	/** A second ward of the same province is one statement more: the province was read with the first ward. */
	@Test
	void sitemapEntries_secondWard_onlyTheWardsReadsMore() throws Exception {
		String elsewhere = visible();
		visible();
		// a seed ward of Đà Nẵng (48) other than the fixture's; a place is no display condition
		assertEquals(1, jdbc.update("update listing_publications set province_code = '48', ward_code = '20194'"
				+ " where listing_id = ?", elsewhere));

		ListingSitemapView[] answer = new ListingSitemapView[1];
		long statements = counter.count(() -> answer[0] = feed.sitemapEntries(null));

		assertEquals(2, answer[0].entries().stream().map(ListingSitemapEntryView::wardCodeOrNull).distinct().count());
		assertEquals(MEASURED_FEED + 1, statements);
	}

	private static List<String> codesOf(ListingSitemapView answer) {
		return answer.entries().stream().map(ListingSitemapEntryView::code).toList();
	}

	private String codeOf(String listingId) {
		return jdbc.queryForObject("select code from listings where id = ?", String.class, listingId);
	}

	private String unitOf(String listingId) {
		return jdbc.queryForObject("select unit_id from listings where id = ?", String.class, listingId);
	}

	/** A visible listing by the steps of {@code ListingPublicListStatementsPostgresTest.visible}; answers its id. */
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
		return listingId;
	}
}
