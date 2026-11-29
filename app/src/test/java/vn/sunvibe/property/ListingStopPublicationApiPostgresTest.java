package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.listing.core.application.shared.external.property.UnitProfileFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitProfilePort;

/**
 * The live row a resume and a reinstatement to Published write (listing-publish E06-S8 spec E06S8-D7, ST-21, ST-22;
 * ADR-012 decision 1; E06S7-D11): a listing stored Published without a row (put live before E06-S7, its row deleted by
 * SQL in each test) gets it from the Live revision; a Live revision submitted before the fee-name check has its names
 * checked once: a failing name gives no row while the command succeeds, passing names give the row. The fee-name fixture
 * is {@code ListingPreCheckFeeNamesApiPostgresTest}'s. Needs Docker.
 */
class ListingStopPublicationApiPostgresTest extends ListingStopApiTestBase {

	/** listing-publish example 14: a phone number in a fee name. */
	private static final String UNCHECKED_NAME = "Gửi xe, gọi 0905 123 456";
	private static final String PASSING_NAME = "Gửi xe máy";

	@Autowired
	UnitProfilePort unitProfiles;

	@Override
	String phonePrefix() {
		return "0877";
	}

	/** ST-21: paused, then resumed: the row written from the Live revision, shown. */
	@Test
	void resume_publishedWithoutRow_rowWrittenShown() throws Exception {
		String listingId = liveListing().listingId();
		withoutRow(listingId);
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));

		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));

		assertEquals(1, publicationRows(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/** ST-21: urgently unpublished, then reinstated to Published: the row written from the Live revision, shown. */
	@Test
	void reinstate_publishedWithoutRow_rowWrittenShown() throws Exception {
		String listingId = liveListing().listingId();
		withoutRow(listingId);
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));

		ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));

		assertEquals(1, publicationRows(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/** ST-22: an unchecked fee name that breaks a rule: the resume and the reinstatement succeed, no row, hidden. */
	@Test
	void resumeOrReinstate_uncheckedBrokenFeeName_noRowHidden() throws Exception {
		String resumed = liveBeforeTheCheck(UNCHECKED_NAME);
		withoutRow(resumed);
		ok(pause(sale, resumed, pauseBody(versionOf(resumed), "OTHER", STOP_NOTE)));

		ok(resume(sale, resumed, resumptionBody(versionOf(resumed))));

		assertEquals(List.of("PUBLISHED", "rows 0", "404 NOT_FOUND"), List.of(state(resumed),
				"rows " + publicationRows(resumed), codeOf(publicRead(publicCodeOf(resumed)))));

		String reinstated = liveBeforeTheCheck(UNCHECKED_NAME);
		withoutRow(reinstated);
		ok(takeDown(manager, reinstated, takedownBody(versionOf(reinstated), "COMPLAINT", TAKEDOWN_NOTE)));

		ok(reinstate(reviewer, reinstated, reinstatementBody(versionOf(reinstated), REINSTATEMENT_NOTE)));

		assertEquals(List.of("PUBLISHED", "rows 0", "404 NOT_FOUND"), List.of(state(reinstated),
				"rows " + publicationRows(reinstated), codeOf(publicRead(publicCodeOf(reinstated)))));
	}

	/** ST-22: unchecked fee names that pass: the row written, shown, after the resume and after the reinstatement. */
	@Test
	void resumeOrReinstate_uncheckedPassingNames_rowWrittenShown() throws Exception {
		String resumed = liveBeforeTheCheck(PASSING_NAME);
		withoutRow(resumed);
		ok(pause(sale, resumed, pauseBody(versionOf(resumed), "OTHER", STOP_NOTE)));

		ok(resume(sale, resumed, resumptionBody(versionOf(resumed))));

		assertEquals(1, publicationRows(resumed));
		assertEquals(200, publicRead(publicCodeOf(resumed)).status());

		String reinstated = liveBeforeTheCheck(PASSING_NAME);
		withoutRow(reinstated);
		ok(takeDown(manager, reinstated, takedownBody(versionOf(reinstated), "COMPLAINT", TAKEDOWN_NOTE)));

		ok(reinstate(reviewer, reinstated, reinstatementBody(versionOf(reinstated), REINSTATEMENT_NOTE)));

		assertEquals(1, publicationRows(reinstated));
		assertEquals(200, publicRead(publicCodeOf(reinstated)).status());
	}

	/** The listing's publication row deleted by SQL, as for a listing put live before E06-S7 (E06S7-D4). */
	private void withoutRow(String listingId) {
		jdbc.update("delete from listing_publications where listing_id = ?", listingId);
		assertEquals(0, publicationRows(listingId));
	}

	/**
	 * The fixture of {@code ListingPreCheckFeeNamesApiPostgresTest}: the second fee of the version in effect named by
	 * SQL, the content and the snapshot over HTTP, the submission by SQL with the flag false, a valid confirmation and the
	 * approval over HTTP, which puts the revision live.
	 */
	private String liveBeforeTheCheck(String secondFeeName) throws Exception {
		Drafting drafting = listingInEffect();
		String listingId = drafting.listingId();
		assertEquals(1, jdbc.update("update brokerage_agreement_version_fees set name = ? where fee_no = 2 and"
				+ " version_id = (select id from brokerage_agreement_versions where agreement_id = ? and version_no = 1)",
				secondFeeName, drafting.chain().agreementId()));
		completeDraft(drafting);
		UnitProfileFacts unit = unitProfiles.profile(drafting.chain().unitId()).orElseThrow();
		assertEquals(1, jdbc.update("update listing_revisions set status = 'PENDING_REVIEW', unit_asset_type = ?,"
				+ " unit_province_code = ?, unit_province_name = ?, unit_ward_code = ?, unit_ward_name = ?,"
				+ " unit_bedrooms = ?, unit_bathrooms = ?, unit_area_sqm = ?, submitted_at = ?, submitted_by = ?,"
				+ " fee_names_checked = false where listing_id = ? and revision_no = 1", unit.assetTypeOrNull(),
				unit.provinceCodeOrNull(), unit.provinceNameOrNull(), unit.wardCodeOrNull(), unit.wardNameOrNull(),
				unit.bedrooms(), unit.bathrooms(), unit.areaSqm(),
				Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS)), sale.userId(), listingId));
		assertEquals(201, recordFreshness(sale, listingId, validRecord(dataVersion(listingId))).status());
		decided(reviewer, listingId, "1", approval(dataVersion(listingId)));
		assertEquals(List.of("LIVE", "PUBLISHED"), List.of(revisionStatus(listingId, 1), state(listingId)));
		return listingId;
	}
}
