package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a checker reads about earlier stops before they call a landlord, and about the lead's other evidence (property-create
 * paper-owner spec 7.2). Needs Docker.
 */
class PaperCheckContextApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Trước";

	@Override
	String phonePrefix() {
		return "0998";
	}

	private static Instant anHourAgo() {
		return Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
	}

	/** Null when the field is null; a missing field fails. */
	private static Instant time(JsonNode context, String field) {
		assertTrue(context.has(field), field);
		return context.path(field).isNull() ? null : Instant.parse(context.path(field).asString());
	}

	/** A selected house of this landlord with evidence that waits. */
	private String waiting(String text, String phone) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, phone);
		return lead;
	}

	private void assertStops(Instant earliest, Instant onAnyHome, String leadId) throws Exception {
		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(earliest, time(context, "earliestContactAfter"));
		assertEquals(onAnyHome, time(context, "latestStopOnAnyHome"));
	}

	@Test
	void context_earliestContact_eachSource() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		Instant called = stop.minusSeconds(3600);

		String phone = recordPhone();
		String party = paper.record(phone);
		String nothing = waiting("Context No Stop", phone);
		assertStops(null, null, nothing);

		String ofLead = waiting("Context Lead Stop", recordPhone());
		paper.withdrawalRecorded(intakeId(ofLead), stop);
		assertStops(stop, null, ofLead);

		Passed account = house(unique("Context Account Stop"));
		Instant byAccount = withdrawnByAccount(account);
		recorded(account.leadId(), NAME, recordPhone());
		assertStops(byAccount, null, account.leadId());

		TwoLeads home = twoLeadsOneHome("Context Home Stop", called);
		paper.withdraw(home.secondProof(), stop);
		recorded(home.first().leadId(), NAME, home.phone());
		assertStops(stop, null, home.first().leadId());
		// A lead that can still link to that home has not stopped, and reads when the home did; a correction stops it again
		String mayLink = waiting("Context May Link", home.phone());
		assertStops(null, stop, mayLink);
		paper.correct(home.firstProof(), stop.plusSeconds(60));
		assertStops(null, stop.plusSeconds(60), mayLink);

		paper.stopAll(party, nothing, stop);
		recorded(nothing, NAME, phone);
		assertStops(stop, null, nothing);
		paper.withdrawalRecorded(intakeId(nothing), stop.plusSeconds(60));
		assertStops(stop.plusSeconds(60), null, nothing);
	}

	/** Of a lead's results on one home the latest counts: what an earlier one names stops nothing any more. */
	@Test
	void context_latestStopOnAnyHome_latestResultOnly() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		String phone = recordPhone();
		Passed passed = house(unique("Context Later Result"));
		completedOnPaper(passed, NAME, phone);
		String intake = intakeId(passed.leadId());
		String proof = proofInForce(passed.leadId());
		String record = partyOf(passed.leadId());
		String mayLink = waiting("Context Later Result Link", phone);
		paper.withdraw(proof, stop);
		assertStops(null, stop, mayLink);

		String later = paper.accepted(intake, record, stop.plusSeconds(60));
		assertEquals(1, copies(1, "inventory_intakes", "id = ?", "'id', 'LATER' || n, 'intake_no', 1000 + n, 'source_checklist_id',"
				+ " 'LATERSOURCE' || n, 'completed_at', now() + interval '1 minute', 'proof_id', '" + later + "'", intake));

		assertStops(null, null, mayLink);
	}

	/** Whoever checks learns that the account said no; whoever works or leads the lead does not (paper-owner PL-31). */
	@Test
	void context_accountWithdrawal_checkersOnly() throws Exception {
		Passed passed = house(unique("Context Account Said No"));
		String lead = passed.leadId();
		Instant at = withdrawnByAccount(passed);
		recorded(lead, NAME, recordPhone());

		JsonNode context = checkContextOk(manager, lead);

		assertEquals(at, time(context, "accountWithdrawnAt"));
		assertEquals(0, context.path("withdrawals").path("total").asInt(-1));
		assertEquals(403, checkContext(sale, lead).status());
		assertEquals(403, checkContext(leader, lead).status());
		for (TestUser reader : List.of(sale, leader)) {
			for (Result answer : List.of(block(reader, lead), landlord(reader, lead), withdrawals(reader, lead))) {
				SurveyApiTestSupport.ok(answer);
				assertFalse(answer.rawBody().contains("accountWithdrawnAt"), answer.rawBody());
				assertFalse(answer.rawBody().contains(at.truncatedTo(ChronoUnit.SECONDS).toString().replace("Z", "")), answer.rawBody());
			}
		}
	}

	/** The Sale wrote it down, so it is not the account's own word, although the account's confirmation ended with it. */
	@Test
	void context_staffWithdrewAccount_onlyStaffEntry() throws Exception {
		Passed passed = house(unique("Context Staff Said No"));
		String lead = passed.leadId();
		onAccountPath(() -> proved(passed, owner()));
		homeWithdrawn(sale, lead);
		recorded(lead, NAME, recordPhone());

		JsonNode context = checkContextOk(manager, lead);

		assertEquals(null, time(context, "accountWithdrawnAt"));
		JsonNode withdrawals = context.path("withdrawals");
		assertEquals(1, withdrawals.path("total").asInt());
		JsonNode entry = withdrawals.path("newest").path(0);
		assertEquals("PHONE_CALL", entry.path("channel").asString());
		assertEquals("LANDLORD", entry.path("informant").asString());
		assertFalse(entry.path("recordedByName").asString().isBlank());
		assertEquals(time(entry, "recordedAt"), time(context, "earliestContactAfter"));
	}

	@Test
	void context_stopped_ownEvidenceOnly() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = waiting("Context Stopped", phone);
		String elsewhere = selectedHouse("Context Stopped Elsewhere").leadId();
		assertStopped(false, false, lead);

		paperOwners().stopAll(party, elsewhere, anHourAgo());
		assertStopped(true, true, lead);

		recorded(lead, NAME, phone);
		assertStopped(false, true, lead);
		accepted(manager, lead);
		assertStopped(false, true, lead);

		paperOwners().stopAll(party, elsewhere, Instant.now());
		assertStopped(true, true, lead);
	}

	private void assertStopped(boolean stopped, boolean stoppedBefore, String leadId) throws Exception {
		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(stopped, context.path("stopped").asBoolean(!stopped));
		assertEquals(stoppedBefore, context.path("landlordStoppedBefore").asBoolean(!stoppedBefore));
	}

	/** 251 more homes like the one that was withdrawn: the first 250 codes come, in their order. */
	@Test
	void context_stoppedHomes_bounded() throws Exception {
		String phone = recordPhone();
		Passed passed = house(unique("Context Many Homes"));
		String home = completedOnPaper(passed, NAME, phone).path("propertyId").asString();
		homeWithdrawn(sale, passed.leadId());
		String fresh = waiting("Context Many Homes Fresh", phone);
		String intake = intakeId(passed.leadId());
		try {
			// Homes that came from no intake carry the columns of the direct create
			copies(251, "properties", "id = ?", "'id', 'many-' || n, 'property_code', 'AA-AAA-' || (100000 + n), 'intake_id', null,"
					+ " 'status', 'AVAILABLE', 'property_type', 'STUDIO', 'district', 'Hải Châu', 'bedrooms', 1, 'bathrooms', 1,"
					+ " 'square_meters', 30, 'monthly_price', 5000000, 'deposit_price', 5000000, 'min_rent_months', 6", home);
			copies(251, "property_ownerships", "property_id = ?", "'id', 'MANYOWNER' || n, 'property_id', 'many-' || n", home);
			copies(251, "inventory_intakes", "id = ?", "'id', 'MANYROW' || n, 'intake_no', 1000 + n, 'source_checklist_id', 'MANYSOURCE' || n,"
					+ " 'result_property_id', 'many-' || n", intake);

			JsonNode codes = checkContextOk(manager, fresh).path("returnAfterWithdrawal").path("stoppedPropertyCodes");

			List<String> expected = new ArrayList<>();
			for (int number = 1; number <= 250; number++) {
				expected.add("AA-AAA-" + (100000 + number));
			}
			List<String> shown = new ArrayList<>();
			codes.forEach(code -> shown.add(code.asString()));
			assertEquals(expected, shown);
		} finally {
			jdbc.update("delete from inventory_intakes where id like 'MANYROW%'");
			jdbc.update("delete from property_ownerships where id like 'MANYOWNER%'");
			jdbc.update("delete from properties where id like 'many-%'");
		}
	}

	/** So many rows like this one, with these fields of their own; answers how many. */
	private int copies(int rows, String table, String condition, String fields, String id) {
		return jdbc.update("insert into " + table + " select (jsonb_populate_record(original, jsonb_build_object(" + fields
				+ "))).* from " + table + " original, generate_series(1, " + rows + ") n where " + condition, id);
	}

	/** The typed and the stored name are equal in both, and only the record in use keeps its name whatever the paper says. */
	@Test
	void context_recordInUse_sameNames() throws Exception {
		String phone = recordPhone();
		paperOwners().record(phone);
		String used = selectedHouse("Context In Use").leadId();
		recorded(used, "Record Holder", phone);
		String unused = waiting("Context Not In Use", recordPhone());

		for (Map.Entry<String, Boolean> lead : Map.of(used, true, unused, false).entrySet()) {
			JsonNode context = checkContextOk(manager, lead.getKey());
			assertFalse(context.path("nameDiffers").asBoolean(true));
			assertEquals(lead.getValue(), context.path("recordInUse").asBoolean(!lead.getValue()));
		}
	}

	private Result contextOf(TestUser caller, String leadId, String proofId) throws Exception {
		return api.get(caller, base(leadId) + "/paper-check-context?proofId=" + proofId);
	}

	/** Evidence waits while an acceptance that a stop ended is still there: it is listed, shown on demand, and cancelled so. */
	@Test
	void context_olderAcceptance_byProofId() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = selectedHouse("Context Older").leadId();
		String older = paperOwners().accepted(intakeId(lead), party, anHourAgo());
		assertEquals(0, checkContextOk(manager, lead).path("otherEvidence").size());
		paperOwners().stopAll(party, lead, Instant.now());
		recorded(lead, NAME, phone);
		String waits = proofInForce(lead);

		JsonNode latest = checkContextOk(manager, lead);

		assertEquals(waits, latest.path("proofId").asString());
		assertEquals(1, latest.path("otherEvidence").size(), latest.toString());
		JsonNode other = latest.path("otherEvidence").path(0);
		assertEquals(older, other.path("proofId").asString());
		assertTrue(other.path("accepted").asBoolean());
		assertTrue(other.path("onCurrentIntake").asBoolean());

		Result asked = contextOf(manager, lead, older);
		SurveyApiTestSupport.ok(asked);
		assertEquals(older, asked.body().path("proofId").asString());
		assertTrue(asked.body().path("accepted").asBoolean());
		assertEquals(waits, asked.body().path("otherEvidence").path(0).path("proofId").asString());
		assertFalse(asked.body().path("otherEvidence").path(0).path("accepted").asBoolean(true));
		SurveyApiTestSupport.ok(cancelPaper(manager, lead, cancellation(asked.body())));

		assertRefused(404, "NOT_FOUND", contextOf(manager, lead, older));
		assertEquals(0, checkContextOk(manager, lead).path("otherEvidence").size());
		SurveyApiTestSupport.ok(contextOf(manager, lead, waits));
	}

	@Test
	void context_proofIdOfAnotherLead_404() throws Exception {
		String phone = recordPhone();
		String lead = waiting("Context Own Evidence", phone);
		String foreign = proofInForce(waiting("Context Foreign Evidence", phone));
		String over = waiting("Context Refused Evidence", phone);
		String refused = proofInForce(over);
		paperRefused(manager, over, "OTHER");
		int before = accessRows(lead, READ);

		for (String proofId : List.of(foreign, UNKNOWN_ID, "%00", "A%00", "", "x".repeat(500))) {
			assertRefused(404, "NOT_FOUND", contextOf(manager, lead, proofId));
		}
		assertRefused(404, "NOT_FOUND", contextOf(manager, over, refused));

		assertEquals(before, accessRows(lead, READ));
	}

	/** A manager with a part in the lead is told so, whatever id they name, and each attempt leaves its row. */
	@Test
	void context_partInTheLead_403BeforeTheId() throws Exception {
		String lead = selectedHouse("Context Part In The Lead").leadId();
		recorded(lead, NAME, recordPhone());
		TestUser assignee = staff("Context Assignee", "SALES_MANAGER");
		jdbc.update("update owner_leads set assigned_user_id = ? where id = ?", assignee.userId(), lead);

		for (String proofId : List.of(proofInForce(lead), UNKNOWN_ID)) {
			int before = accessRows(lead, DENIED);
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(assignee, lead, proofId));
			assertEquals(before + 1, accessRows(lead, DENIED));
		}
	}

	/** Who may check the newer evidence, but recorded the older one: independence is asked for the one that is named. */
	@Test
	void context_proofIdExcluded_403() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = selectedHouse("Context Excluded").leadId();
		String older = paperOwners().accepted(intakeId(lead), party, anHourAgo());
		TestUser recorder = staff("Context Recorder", "SALES_MANAGER");
		recordedBy(older, recorder);
		paperOwners().stopAll(party, lead, Instant.now());
		recorded(lead, NAME, phone);

		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(recorder, lead, older));
		SurveyApiTestSupport.ok(contextOf(manager, lead, older));
		JsonNode latest = checkContextOk(recorder, lead);
		assertEquals(proofInForce(lead), latest.path("proofId").asString());
	}
}
