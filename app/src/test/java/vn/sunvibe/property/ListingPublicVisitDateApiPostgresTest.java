package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The KT-1 date of the public read over HTTP on PostgreSQL (listing-detail E07-S3 spec E07S3-D5 to D9): the Vietnam date
 * of the latest visit with a PASSED, unmarked checklist among the source revisions of the unit's USABLE intakes. The
 * basis lead's date, a second lead's intake on the same unit whose evidence is held (SUSPENDED, so not counted although
 * its revision stays PASSED and unmarked), and two usable intakes, the later visit answered. The visit times are written
 * from the JVM as {@link Timestamp} (testing.md). Its annotations are those of {@link ListingPublicReadApiTestBase}, so
 * the context is shared. Needs Docker.
 */
class ListingPublicVisitDateApiPostgresTest extends ListingPublicReadApiTestBase {

	/** 2026-11-20 01:00 in Vietnam. */
	private static final Instant BASIS_VISIT = Instant.parse("2026-11-19T18:00:00Z");
	/** 2026-11-25 03:00 in Vietnam, later than the basis visit. */
	private static final Instant LATER_VISIT = Instant.parse("2026-11-24T20:00:00Z");

	@Override
	String phonePrefix() {
		return "0994";
	}

	/** E07S3-D9: the basis revision's arrival, an evening in UTC, answers its Vietnam date, the next day. */
	@Test
	void publicRead_passedSource_vietnamArrivalDate() throws Exception {
		Drafting live = liveListing();
		arrivedAt(basisRevisionOf(live), BASIS_VISIT);

		Result answer = publicRead(publicCodeOf(live.listingId()));

		assertEquals(List.of("200", "surveyVisitedOn 2026-11-20"), List.of(String.valueOf(answer.status()),
				"surveyVisitedOn " + answer.body().path("surveyVisitedOn").asString()));
	}

	/**
	 * E07S3-D5: a second lead's completed intake maps the same unit with a later visit, then that lead's evidence is held:
	 * its revision stays PASSED and unmarked, but the intake is no longer USABLE, so the answer keeps the basis date.
	 */
	@Test
	void publicRead_otherLeadNotUsable_notCounted() throws Exception {
		Drafting live = liveListing();
		arrivedAt(basisRevisionOf(live), BASIS_VISIT);
		Passed second = secondIntakeOnTheUnit(live);
		arrivedAt(second.checklistId(), LATER_VISIT);
		assertEquals(1, jdbc.update("update survey_media set held_at = now(), held_by_user_id = ?, hold_reason = 'SECURITY_INCIDENT' where id = ?",
				leader.userId(), second.photoIds().getFirst()));

		Result answer = publicRead(publicCodeOf(live.listingId()));

		Map<String, Object> revision = jdbc.queryForMap("select status, requalified_at from survey_checklists"
				+ " where id = ?", second.checklistId());
		assertEquals(List.of("second revision PASSED null", "200", "surveyVisitedOn 2026-11-20"), List.of(
				"second revision " + revision.get("status") + " " + revision.get("requalified_at"),
				String.valueOf(answer.status()), "surveyVisitedOn " + answer.body().path("surveyVisitedOn").asString()));
	}

	/** E07S3-D5, D9: two USABLE intakes on the unit: the later visit's Vietnam date is answered. */
	@Test
	void publicRead_twoUsableIntakes_latestDate() throws Exception {
		Drafting live = liveListing();
		arrivedAt(basisRevisionOf(live), BASIS_VISIT);
		Passed second = secondIntakeOnTheUnit(live);
		arrivedAt(second.checklistId(), LATER_VISIT);

		Result answer = publicRead(publicCodeOf(live.listingId()));

		assertEquals(List.of("200", "surveyVisitedOn 2026-11-25"), List.of(String.valueOf(answer.status()),
				"surveyVisitedOn " + answer.body().path("surveyVisitedOn").asString()));
	}

	// ==================== helpers ====================

	/** The source revision of the live listing's lead's completed intake. */
	private String basisRevisionOf(Drafting live) {
		return jdbc.queryForObject("select source_checklist_id from inventory_intakes where lead_id = ?"
				+ " and status = 'COMPLETED'", String.class, live.chain().leadId());
	}

	/** The revision's submitted visit arrival set to that time, written from the JVM. */
	private void arrivedAt(String revisionId, Instant arrival) {
		assertEquals(1, jdbc.update("update survey_checklist_submissions set visit_arrived_at = ? where checklist_id = ?",
				Timestamp.from(arrival), revisionId));
	}

	/**
	 * A second lead's house on the live listing's street, checked for the same owner, linked onto the live listing's
	 * property and unit, vacant and completed: the sequence of {@code IntakeReadinessAcrossLeadsApiPostgresTest} (plan
	 * "Context gaps").
	 */
	private Passed secondIntakeOnTheUnit(Drafting live) throws Exception {
		String propertyId = live.chain().propertyId();
		String street = jdbc.queryForObject("select street from properties where id = ?", String.class, propertyId);
		Passed second = house(street);
		checked(second, live.chain().owner());
		SurveyApiTestSupport.ok(linkTarget(second.leadId(), propertyId, second.spaceIds(),
				List.of(live.chain().unitId())));
		available(second.leadId(), second.spaceIds(), "VACANT");
		completed(second.leadId());
		return second;
	}
}
