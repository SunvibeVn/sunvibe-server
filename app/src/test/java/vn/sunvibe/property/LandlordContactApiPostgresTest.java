package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a manager does about the contact of a landlord whose evidence was accepted (property-create paper-owner spec 4.6;
 * property-create BR-29, E-27, E-29, E-31): the homes pause until somebody else has checked it. Needs Docker.
 */
class LandlordContactApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Nguyễn Thị Liên Hệ";
	private static final String NEW_NAME = "Nguyễn Thị Tên Mới";
	private static final String CHANGED = "CONTACT_CHANGED";
	private static final String TRIED = "LANDLORD_CONTACT_TRIED";
	private static final String TAKEN = "LANDLORD_NUMBER_TAKEN";
	private static final String REFUSED = "LANDLORD_PHONE_REFUSED";
	private static final String RESTORATION = "lead-phone-restoration";
	/** The commands that need somebody who had no part in the record. */
	private static final Set<String> OF_A_CHECKER = Set.of(RESTORATION);

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0798";
	}

	/** Accepted evidence of a landlord on an open intake: its lead, its id, the record and the phone the record has. */
	private record Accepted(String leadId, String proofId, String record, String phone) {
	}

	private Accepted accepted(String text) throws Exception {
		String phone = recordPhone();
		return acceptedOf(paperOwners().record(phone), phone, text);
	}

	private Accepted acceptedOf(String record, String phone, String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		return new Accepted(lead, paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600)), record, phone);
	}

	/** One home with the results of two leads, and a third lead with another home of the same landlord. */
	private record Homes(TwoLeads shared, Home elsewhere) {

		List<String> leads() {
			return List.of(shared.first().leadId(), shared.second().leadId(), elsewhere.leadId());
		}
	}

	private Homes homes(String text) throws Exception {
		TwoLeads shared = twoLeadsOneHome(text, Instant.now().minusSeconds(3600));
		Homes homes = new Homes(shared, homeOf(shared.party(), text + " Elsewhere"));
		assertEquals(List.of(true, true, true), usable(homes));
		return homes;
	}

	private List<Boolean> usable(Homes homes) throws Exception {
		List<Boolean> usable = new ArrayList<>();
		for (String lead : homes.leads()) {
			usable.add(usable(lead));
		}
		return usable;
	}

	private void assertSetAgrees(Homes homes) {
		UnitIntakeParity parity = new UnitIntakeParity(unitIntakes, readiness, jdbc);
		parity.check(homes.leads().get(0), homes.leads().get(1));
		parity.check(homes.leads().get(2));
	}

	/** Refused at these entries, with nothing stored but the attempt and what the log says of the refusal. */
	private Result assertNotChanged(int status, String code, Accepted accepted, Map<String, Object> body, String... entries)
			throws Exception {
		Map<String, String> owners = ownersOf(accepted.record());
		Result answer = assertNothingStored(status, code, accepted.leadId(), () -> changeContact(admin, accepted.leadId(), body),
				entries);
		assertEquals(owners, ownersOf(accepted.record()));
		return answer;
	}

	/** What waits on the record for a recheck, with who typed each value. */
	private void assertPending(String record, String name, TestUser nameTyper, String phone, TestUser phoneTyper) {
		Map<String, Object> party = party(record);
		assertEquals(name, party.get("pending_name"));
		assertEquals(nameTyper == null ? null : nameTyper.userId(), party.get("pending_name_by_user_id"));
		assertEquals(phone, party.get("pending_phone"));
		assertEquals(phoneTyper == null ? null : phoneTyper.userId(), party.get("pending_phone_by_user_id"));
	}

	/** The only log row of this action on the lead. */
	private Map<String, Object> logRow(String leadId, String action) {
		return jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action = ?", leadId, action);
	}

	// ==================== a change ====================

	/** Every home of the landlord pauses, on whatever lead; the stored contact and every intake stay as they are. */
	@Test
	void change_pausesAll() throws Exception {
		Homes homes = homes("Contact Pauses");
		String record = homes.shared().party();
		String lead = homes.leads().get(1);
		String phone = recordPhone();
		Map<String, Object> before = party(record);
		List<Map<String, Object>> rows = new ArrayList<>();
		for (String each : homes.leads()) {
			rows.add(intakeRow(each));
		}

		JsonNode answer = contactChanged(admin, lead, NEW_NAME, phone);

		assertEquals(List.of(false, false, false), usable(homes));
		assertSetAgrees(homes);
		assertEquals(Set.of("UNVERIFIED"), new HashSet<>(ownersOf(record).values()));
		assertEquals(2, ownersOf(record).size());
		assertPending(record, NEW_NAME, admin, phone, admin);
		Map<String, Object> after = party(record);
		for (String kept : List.of("full_name", "phone", "state", "stops", "checked_at", "name_by_user_id", "phone_by_user_id")) {
			assertEquals(before.get(kept), after.get(kept), kept);
		}
		assertEquals((Long) before.get("version") + 1, after.get("version"));
		assertNotNull(after.get("recheck_since"));
		Map<String, Object> entry = lastHistory(record);
		assertEquals(CHANGED, entry.get("type"));
		assertEquals(admin.userId(), entry.get("actor_user_id"));
		assertEquals(lead, entry.get("lead_id"));
		assertEquals(after.get("recheck_since"), entry.get("occurred_at"));
		for (int i = 0; i < rows.size(); i++) {
			assertEquals(rows.get(i), intakeRow(homes.leads().get(i)), "no intake is written");
		}
		assertEquals(phone, answer.path("managed").path("pendingPhone").asString());
		assertEquals(2, answer.path("managed").path("affectedProperties").asInt());
	}

	@Test
	void change_countDiffers_409() throws Exception {
		Homes homes = homes("Contact Count");
		Accepted accepted = new Accepted(homes.leads().get(0), homes.shared().firstProof(), homes.shared().party(),
				homes.shared().phone());

		for (int count : List.of(0, 1, 3)) {
			assertNotChanged(409, "AFFECTED_PROPERTIES_CHANGED", accepted,
					with(contact(accepted.proofId(), NAME, null), "affectedProperties", count));
		}

		assertEquals(List.of(true, true, true), usable(homes));
	}

	@Test
	void change_versionDiffers_409() throws Exception {
		Accepted accepted = accepted("Contact Version");
		Map<String, Object> shown = contact(accepted.proofId(), NAME, null);
		SurveyApiTestSupport.ok(changeContact(admin, accepted.leadId(), shown));

		assertNotChanged(409, "CONCURRENT_MODIFICATION", accepted, with(shown, "fullName", NEW_NAME));
	}

	/** A staff phone, or one that nobody could say anything about (BR-24). */
	@Test
	void change_staffPhone_400_logged() throws Exception {
		Accepted accepted = accepted("Contact Staff Phone");
		String phone = recordPhone();
		becomesStaffPhone(phone);

		Result answer = assertNotChanged(400, "LANDLORD_CONTACT_NOT_ACCEPTED", accepted, contact(accepted.proofId(), NEW_NAME, phone),
				"phone");

		assertFalse(answer.rawBody().contains(phone.substring(3)), answer.rawBody());
		Map<String, Object> row = logRow(accepted.leadId(), REFUSED);
		assertEquals(admin.userId(), row.get("user_id"));
		assertEquals(proofRow(accepted.proofId()).get("intake_id"), row.get("intake_id"));
		assertNull(row.get("party_id"));

		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		assertNotChanged(400, "LANDLORD_CONTACT_NOT_ACCEPTED", accepted, contact(accepted.proofId(), null, recordPhone()), "phone");
		assertEquals(2, accessRows(accepted.leadId(), REFUSED));

		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		assertNotChanged(500, "INTERNAL_ERROR", accepted, contact(accepted.proofId(), null, recordPhone()));
		assertEquals(2, accessRows(accepted.leadId(), REFUSED));
		assertEquals(3, accessRows(accepted.leadId(), TRIED));
	}

	/** Until the recheck both numbers are this landlord's: nobody else gets one, and evidence with either is theirs. */
	@Test
	void change_bothPhonesTaken() throws Exception {
		Accepted accepted = accepted("Contact Both");
		String pending = recordPhone();
		contactChanged(admin, accepted.leadId(), null, pending);
		Accepted other = accepted("Contact Both Other");

		for (String phone : List.of(accepted.phone(), pending)) {
			String lead = selectedHouse("Contact Both Lead").leadId();
			recorded(lead, NAME, phone);
			assertEquals(accepted.record(), partyOf(lead), phone);
			assertNotChanged(409, TAKEN, other, contact(other.proofId(), null, phone), "phone", "holder.USED");
		}
	}

	/** Whether the holder is in use says what to do about it; the log names the record that was to be changed. */
	@Test
	void change_numberTaken_409_logged() throws Exception {
		Accepted used = accepted("Contact Taken Used");
		String waiting = recordPhone();
		String lead = selectedHouse("Contact Taken Waiting").leadId();
		recorded(lead, NAME, waiting);
		String holder = partyOf(lead);

		for (Map.Entry<String, String> taken : Map.of(used.phone(), "holder.USED", waiting, "holder.UNUSED").entrySet()) {
			Accepted accepted = accepted("Contact Taken");

			Result answer = assertNotChanged(409, TAKEN, accepted, contact(accepted.proofId(), null, taken.getKey()), "phone",
					taken.getValue());

			for (String hidden : List.of(taken.getKey().substring(3), used.record(), holder)) {
				assertFalse(answer.rawBody().contains(hidden), answer.rawBody());
			}
			Map<String, Object> row = logRow(accepted.leadId(), TAKEN);
			assertEquals(admin.userId(), row.get("user_id"));
			assertEquals(accepted.record(), row.get("party_id"));
			assertEquals(proofRow(accepted.proofId()).get("intake_id"), row.get("intake_id"));
		}
	}

	/** A number whose holder was discarded is free again (4.1). */
	@Test
	void change_numberOfDiscarded_ok() throws Exception {
		String phone = recordPhone();
		String lead = selectedHouse("Contact Free Number").leadId();
		recorded(lead, NAME, phone);
		paperRefused(manager, lead, "OTHER");
		assertNotNull(jdbc.queryForObject("select max(discarded_at) from landlord_parties where phone = ?", Timestamp.class, phone));

		contactChanged(admin, accepted("Contact Free").leadId(), null, phone);
	}

	/** Nobody left to check, or no lead left whose number could be called: a manager says that they know (E-29). */
	@Test
	void change_deadEnd_needsConfirmation() throws Exception {
		Accepted accepted = accepted("Contact Dead End");
		Map<String, Object> body = contact(accepted.proofId(), null, recordPhone());

		ports.checker(LandlordTestPorts.Mode.LEAVES_OUT);
		assertNotChanged(409, "LANDLORD_DEAD_END", accepted, body, "checkersLeft");
		ports.leadPhone(LandlordTestPorts.Mode.LEAVES_OUT);
		assertNotChanged(409, "LANDLORD_DEAD_END", accepted, body, "checkersLeft", "leadNumbersLeft");
		ports.checker(LandlordTestPorts.Mode.REAL);
		assertNotChanged(409, "LANDLORD_DEAD_END", accepted, body, "leadNumbersLeft");
		ports.leadPhone(LandlordTestPorts.Mode.FAILS);
		assertNotChanged(500, "INTERNAL_ERROR", accepted, with(body, "deadEndConfirmed", true));

		ports.leadPhone(LandlordTestPorts.Mode.LEAVES_OUT);
		ports.checker(LandlordTestPorts.Mode.LEAVES_OUT);
		SurveyApiTestSupport.ok(changeContact(admin, accepted.leadId(), with(body, "deadEndConfirmed", true)));
		assertPending(accepted.record(), null, null, (String) body.get("phone"), admin);
	}

	/** The dead end is asked last: it hides no other refusal. */
	@Test
	void change_deadEnd_afterEveryOtherRefusal() throws Exception {
		Accepted accepted = accepted("Contact Dead End Last");
		String taken = accepted("Contact Dead End Holder").phone();
		ports.checker(LandlordTestPorts.Mode.LEAVES_OUT);

		assertNotChanged(409, TAKEN, accepted, contact(accepted.proofId(), null, taken), "phone", "holder.USED");
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), null, accepted.phone()));
	}

	@Test
	void change_nothingNew_400() throws Exception {
		Accepted accepted = accepted("Contact Nothing New");
		String stored = (String) party(accepted.record()).get("full_name");

		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), stored, accepted.phone()));
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), " " + stored + " ", null));
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), null, null));
	}

	/** The stored value, typed again, takes the waiting one back; somebody still has to check (P6-D24). */
	@Test
	void change_backToStored_markStays() throws Exception {
		Homes homes = homes("Contact Back");
		String record = homes.shared().party();
		String lead = homes.leads().get(0);
		contactChanged(admin, lead, NEW_NAME, recordPhone());
		Object mark = party(record).get("recheck_since");

		contactChanged(admin, lead, null, homes.shared().phone());

		assertPending(record, NEW_NAME, admin, null, null);
		contactChanged(admin, lead, (String) party(record).get("full_name"), homes.shared().phone());
		assertPending(record, null, null, null, null);
		assertEquals(mark, party(record).get("recheck_since"));
		assertEquals(List.of(CHANGED, CHANGED, CHANGED), historyOf(record));
		assertEquals(List.of(false, false, false), usable(homes));
	}

	@Test
	void change_pendingAgain_400() throws Exception {
		Accepted accepted = accepted("Contact Again");
		String phone = recordPhone();
		contactChanged(admin, accepted.leadId(), NEW_NAME, phone);

		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), NEW_NAME, phone));
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), null, phone));
	}

	/** The phone may be sent along or left out; none waits then. */
	@Test
	void change_onlyName_phoneUntouched() throws Exception {
		for (boolean sent : List.of(true, false)) {
			Accepted accepted = accepted("Contact Only Name");

			JsonNode answer = contactChanged(admin, accepted.leadId(), "  Nguyễn  Thị  Tên Mới ", sent ? accepted.phone() : null);

			assertPending(accepted.record(), NEW_NAME, admin, null, null);
			assertEquals(accepted.phone(), party(accepted.record()).get("phone"));
			assertEquals(accepted.phone(), answer.path("phone").asString());
			assertTrue(answer.path("managed").path("pendingPhone").isNull(), answer.toString());
		}
	}

	/** Each waiting value has its own typer: who sends the other one again did not type it. */
	@Test
	void change_nameTyperMovesAlone() throws Exception {
		Accepted accepted = accepted("Contact Typers");
		String phone = recordPhone();
		contactChanged(admin, accepted.leadId(), NAME, phone);
		TestUser second = staff("Contact Second Typer", "SALES_MANAGER");

		contactChanged(second, accepted.leadId(), NEW_NAME, phone);

		assertPending(accepted.record(), NEW_NAME, second, phone, admin);
	}

	/** No gate is asked, and the switch of the paper path is about new evidence (4.6). */
	@Test
	void change_closedLead_ok() throws Exception {
		Accepted accepted = accepted("Contact Closed Lead");
		closed(accepted.leadId());

		Result answer = changeContact(admin, accepted.leadId(), contact(accepted.proofId(), NEW_NAME, null));

		SurveyApiTestSupport.ok(answer);
		assertPending(accepted.record(), NEW_NAME, admin, null, null);
	}

	@Test
	void change_switchOff_ok() throws Exception {
		Accepted accepted = accepted("Contact Switch Off");
		ports.paperPath(false);

		contactChanged(admin, accepted.leadId(), null, recordPhone());

		assertEquals(CHANGED, lastHistory(accepted.record()).get("type"));
	}

	/** Only an acceptance that still counts says whose record a lead may speak of. */
	@Test
	void change_cancelledProof_404() throws Exception {
		Accepted accepted = accepted("Contact Cancelled");
		Map<String, Object> body = contact(accepted.proofId(), NEW_NAME, null);
		acceptedOf(accepted.record(), accepted.phone(), "Contact Cancelled Elsewhere");
		paperOwners().cancel(accepted.proofId(), Instant.now());
		assertNotChanged(404, "NOT_FOUND", accepted, body);
		assertNotChanged(404, "NOT_FOUND", accepted, with(body, "proofId", UNKNOWN_ID));
		assertNotChanged(404, "NOT_FOUND", accepted, with(body, "proofId",
				paperOwners().waiting(intakeId(accepted.leadId()), accepted.record())));
	}

	/** A lead that had evidence accepted for two landlords speaks for each of them. */
	@Test
	void change_secondRecordOfTheLead_byProofId() throws Exception {
		Accepted first = accepted("Contact Two Records");
		String second = paperOwners().record(recordPhone());
		String latest = paperOwners().accepted(intakeId(first.leadId()), second, Instant.now().minusSeconds(60));
		Map<String, Object> untouched = party(second);

		Result answer = changeContact(admin, first.leadId(), contact(first.proofId(), NEW_NAME, null));

		SurveyApiTestSupport.ok(answer);
		assertEquals(first.proofId(), answer.body().path("managed").path("proofId").asString());
		assertPending(first.record(), NEW_NAME, admin, null, null);
		assertEquals(untouched, party(second));
		SurveyApiTestSupport.ok(changeContact(admin, first.leadId(), contact(latest, NEW_NAME, null)));
		assertPending(second, NEW_NAME, admin, null, null);
	}

	/** A new contact is no word of the landlord. */
	@Test
	void change_afterLandlordStop_staysStopped() throws Exception {
		Homes homes = homes("Contact Stopped");
		String record = homes.shared().party();
		everyHomeStopped(manager, homes.leads().get(0), homes.shared().firstProof());

		contactChanged(admin, homes.leads().get(0), null, recordPhone());

		assertEquals("STOPPED", party(record).get("state"));
		assertEquals(1, party(record).get("stops"));
		assertEquals(List.of("STOPPED", CHANGED), historyOf(record));
		assertEquals(List.of(false, false, false), usable(homes));
	}

	// ==================== a release ====================

	/** Refused at these entries, with nothing stored but the attempt. */
	private void assertNotReleased(int status, String code, Accepted accepted, Map<String, Object> body, String... entries)
			throws Exception {
		Map<String, String> owners = ownersOf(accepted.record());
		assertNothingStored(status, code, accepted.leadId(), () -> releasePhone(admin, accepted.leadId(), body), entries);
		assertEquals(owners, ownersOf(accepted.record()));
	}

	/** The leads whose number this record's releases took away, one entry for each history row. */
	private List<String> droppedLeads(String record) {
		return jdbc.queryForList("select lead_id from landlord_party_history where party_id = ? and type = 'LEAD_PHONE_DROPPED'"
				+ " order by lead_id", String.class, record);
	}

	private static List<String> sorted(String... leads) {
		return Stream.of(leads).sorted().toList();
	}

	/**
	 * The number of a lead that left the very phone counts no more, nor one that nobody can say anything about. Asked are the
	 * leads with evidence that waits or was accepted once; the number is free for another landlord.
	 */
	@Test
	void release_marksLeads_numberFree() throws Exception {
		Accepted same = accepted("Release Same");
		leadPhone(same.leadId(), same.phone());
		Accepted another = acceptedOf(same.record(), same.phone(), "Release Another");
		Accepted unknown = acceptedOf(same.record(), same.phone(), "Release Unknown");
		ports.noAnswerAbout(unknown.leadId());
		String waiting = selectedHouse("Release Waiting").leadId();
		paperOwners().waiting(intakeId(waiting), same.record());
		leadPhone(waiting, same.phone());
		Accepted cancelled = acceptedOf(same.record(), same.phone(), "Release Cancelled");
		leadPhone(cancelled.leadId(), same.phone());
		paperOwners().cancel(cancelled.proofId(), Instant.now());
		String refused = selectedHouse("Release Refused").leadId();
		paperOwners().refuse(paperOwners().waiting(intakeId(refused), same.record()), "OTHER", "NOT_ASKED", manager.userId());
		leadPhone(refused, same.phone());

		phoneReleased(admin, another.leadId());

		assertEquals(sorted(same.leadId(), unknown.leadId(), waiting, cancelled.leadId()), droppedLeads(same.record()));
		Map<String, Object> entry = lastHistory(same.record());
		assertEquals("PHONE_RELEASED", entry.get("type"));
		assertEquals(another.leadId(), entry.get("lead_id"));
		assertEquals(admin.userId(), entry.get("actor_user_id"));
		assertEquals("The number belongs to somebody else now", entry.get("basis"));
		assertEquals(entry.get("occurred_at"), party(same.record()).get("recheck_since"));

		ports.reset();
		String next = selectedHouse("Release Next Landlord").leadId();
		recorded(next, NAME, same.phone());
		assertNotEquals(same.record(), partyOf(next));
		accepted(manager, next);
	}

	/** Every home pauses, and what waited for a recheck goes with the phone. */
	@Test
	void release_dropsPendingValues() throws Exception {
		Homes homes = homes("Release Pending");
		String record = homes.shared().party();
		String lead = homes.leads().get(0);
		contactChanged(admin, lead, NEW_NAME, recordPhone());
		Map<String, Object> before = party(record);

		JsonNode answer = phoneReleased(manager, lead);

		assertPending(record, null, null, null, null);
		Map<String, Object> after = party(record);
		assertNull(after.get("phone"));
		assertNull(after.get("phone_by_user_id"));
		assertEquals(before.get("full_name"), after.get("full_name"));
		assertEquals(before.get("recheck_since"), after.get("recheck_since"));
		assertEquals(Set.of("UNVERIFIED"), new HashSet<>(ownersOf(record).values()));
		assertEquals(List.of(false, false, false), usable(homes));
		assertSetAgrees(homes);
		assertTrue(answer.path("phone").isNull() && answer.path("managed").path("release").isNull(), answer.toString());
	}

	/** An answer without the lead's phone would lose a mark in silence, so the release ends (PL-23). */
	@Test
	void release_leadPhonePortFails_nothingStored() throws Exception {
		Accepted accepted = accepted("Release Port Fails");
		leadPhone(accepted.leadId(), accepted.phone());
		ports.leadPhone(LandlordTestPorts.Mode.FAILS);

		assertNotReleased(500, "INTERNAL_ERROR", accepted, with(phoneRelease(accepted.proofId()), "deadEndConfirmed", true));

		assertEquals(1, accessRows(accepted.leadId(), TRIED));
		assertEquals(List.of(), droppedLeads(accepted.record()));
	}

	@Test
	void release_repeatedAfterFailure_marksTheLeads() throws Exception {
		Accepted accepted = accepted("Release Repeated");
		leadPhone(accepted.leadId(), accepted.phone());
		Map<String, Object> body = with(phoneRelease(accepted.proofId()), "deadEndConfirmed", true);
		ports.leadPhone(LandlordTestPorts.Mode.FAILS);
		assertNotReleased(500, "INTERNAL_ERROR", accepted, body);
		ports.leadPhone(LandlordTestPorts.Mode.REAL);

		SurveyApiTestSupport.ok(releasePhone(admin, accepted.leadId(), body));

		assertEquals(List.of(accepted.leadId()), droppedLeads(accepted.record()));
	}

	/** A lead is marked once for one record, however often that record gives up a phone; for another record it is marked anew. */
	@Test
	void release_twice_oneMarkPerLead() throws Exception {
		Accepted accepted = accepted("Release Twice");
		leadPhone(accepted.leadId(), accepted.phone());
		phoneReleased(admin, accepted.leadId());
		paperOwners().phone(accepted.record(), accepted.phone());

		phoneReleased(manager, accepted.leadId());

		assertEquals(List.of(accepted.leadId()), droppedLeads(accepted.record()));
		assertEquals(List.of("LEAD_PHONE_DROPPED", "PHONE_RELEASED", "PHONE_RELEASED"), historyOf(accepted.record()));
		Accepted other = new Accepted(accepted.leadId(), null, paperOwners().record(accepted.phone()), accepted.phone());
		paperOwners().accepted(intakeId(accepted.leadId()), other.record(), Instant.now().minusSeconds(60));
		phoneReleased(admin, accepted.leadId());
		assertEquals(List.of(accepted.leadId()), droppedLeads(other.record()));
	}

	@Test
	void release_withoutPhone_400() throws Exception {
		Accepted accepted = accepted("Release Without Phone");
		phoneReleased(admin, accepted.leadId());

		assertNotReleased(400, "LANDLORD_UNCHANGED", accepted, phoneRelease(accepted.proofId()));
	}

	@Test
	void release_staleOrDeadEnd_409() throws Exception {
		Accepted accepted = accepted("Release Stale");
		Map<String, Object> body = phoneRelease(accepted.proofId());

		assertNotReleased(409, "CONCURRENT_MODIFICATION", accepted, with(body, "landlordVersion", 99));
		assertNotReleased(409, "AFFECTED_PROPERTIES_CHANGED", accepted, with(body, "affectedProperties", 1));
		leadPhone(accepted.leadId(), accepted.phone());
		assertNotReleased(409, "LANDLORD_DEAD_END", accepted, body, "leadNumbersLeft");
		ports.checker(LandlordTestPorts.Mode.LEAVES_OUT);
		assertNotReleased(409, "LANDLORD_DEAD_END", accepted, body, "checkersLeft", "leadNumbersLeft");
	}

	/** Neither the record, its history, the log nor the answer holds the number that was given up. */
	@Test
	void release_numberStandsNowhere() throws Exception {
		Accepted accepted = accepted("Release Nowhere");
		String digits = accepted.phone().substring(3);

		JsonNode answer = phoneReleased(admin, accepted.leadId());

		assertFalse(answer.toString().contains(digits), answer.toString());
		for (String rows : List.of("landlord_parties t where t.id = '" + accepted.record() + "'",
				"landlord_party_history t where t.party_id = '" + accepted.record() + "'",
				"inventory_access_logs t where t.lead_id = '" + accepted.leadId() + "'",
				"inventory_owner_proofs t where t.party_id = '" + accepted.record() + "'")) {
			assertEquals(0, count("select count(*) from " + rows + " and t::text like '%" + digits + "%'"), rows);
			assertTrue(count("select count(*) from " + rows) > 0, rows);
		}
	}

	/** A release asks about a number as a change does (P6-D22). */
	@Test
	void release_countsForTheLimit() throws Exception {
		Accepted accepted = accepted("Release Limit");
		triedBefore(admin, accepted.leadId(), TRIED, 29);
		phoneReleased(admin, accepted.leadId());

		assertNotReleased(429, "LANDLORD_EVIDENCE_LIMIT", accepted, phoneRelease(accepted.proofId()));
		assertEquals(30, accessRows(accepted.leadId(), TRIED));
	}

	/** The new number waits as after any change; until then the landlord has none. */
	@Test
	void change_afterRelease_ok() throws Exception {
		Accepted accepted = accepted("Release Then Change");
		phoneReleased(admin, accepted.leadId());
		String phone = recordPhone();

		contactChanged(manager, accepted.leadId(), null, phone);

		assertPending(accepted.record(), null, null, phone, manager);
		assertNull(party(accepted.record()).get("phone"));
		String lead = selectedHouse("Release Then Change Lead").leadId();
		recorded(lead, NAME, phone);
		assertEquals(accepted.record(), partyOf(lead));
	}

	// ==================== a dropped number of a lead is taken back ====================

	/** Accepted evidence of a lead that left the landlord's own phone, which this manager then released. */
	private Accepted releasedBy(TestUser releaser, String text) throws Exception {
		Accepted accepted = accepted(text);
		leadPhone(accepted.leadId(), accepted.phone());
		phoneReleased(releaser, accepted.leadId());
		assertEquals(List.of(accepted.leadId()), droppedLeads(accepted.record()));
		return accepted;
	}

	private void assertNotTakenBack(int status, String code, TestUser caller, Accepted accepted) throws Exception {
		assertNothingStored(status, code, accepted.leadId(),
				() -> restoreLeadPhone(caller, accepted.leadId(), leadPhoneRestoration(accepted.proofId())));
	}

	private int leadNumbersLeft(TestUser reader, String leadId) throws Exception {
		return landlordOk(reader, leadId).path("managed").path("change").path("leadNumbersLeft").asInt();
	}

	/** The entry of the history is all that is written: the record keeps its version and its mark, and the homes stay paused. */
	@Test
	void takeBack_numberServesAgain() throws Exception {
		Homes homes = homes("Take Back");
		String lead = homes.leads().get(0);
		String record = homes.shared().party();
		leadPhone(lead, homes.shared().phone());
		phoneReleased(admin, lead);
		Map<String, Object> before = party(record);
		assertEquals(2, leadNumbersLeft(manager, lead));

		Result answer = restoreLeadPhone(manager, lead, leadPhoneRestoration(homes.shared().firstProof()));

		SurveyApiTestSupport.ok(answer);
		assertEquals(3, answer.body().path("managed").path("change").path("leadNumbersLeft").asInt());
		assertEquals(before, party(record));
		assertEquals(List.of(false, false, false), usable(homes));
		Map<String, Object> entry = lastHistory(record);
		assertEquals("LEAD_PHONE_RESTORED", entry.get("type"));
		assertEquals(manager.userId(), entry.get("actor_user_id"));
		assertEquals(lead, entry.get("lead_id"));
		assertEquals("The owner of the lead answered on it", entry.get("basis"));
	}

	/** Whoever took the number away does not give it back, also when the contact was checked since (4.6). */
	@Test
	void takeBack_notByReleaser() throws Exception {
		Accepted accepted = releasedBy(admin, "Take Back Releaser");
		assertNotTakenBack(403, "OWNER_CHECK_NOT_ALLOWED", admin, accepted);

		paperOwners().phone(accepted.record(), recordPhone());
		paperOwners().recheck(accepted.record(), null);
		assertNotTakenBack(403, "OWNER_CHECK_NOT_ALLOWED", admin, accepted);

		SurveyApiTestSupport.ok(restoreLeadPhone(manager, accepted.leadId(), leadPhoneRestoration(accepted.proofId())));
	}

	@Test
	void takeBack_notMarked_409() throws Exception {
		Accepted never = accepted("Take Back Never");
		assertNotTakenBack(409, "LANDLORD_RECHECK_STATE", manager, never);
		paperOwners().leadPhoneDropped(accepted("Take Back Other Record").record(), never.leadId(), admin.userId());
		assertNotTakenBack(409, "LANDLORD_RECHECK_STATE", manager, never);

		Accepted once = releasedBy(admin, "Take Back Once");
		SurveyApiTestSupport.ok(restoreLeadPhone(manager, once.leadId(), leadPhoneRestoration(once.proofId())));
		assertNotTakenBack(409, "LANDLORD_RECHECK_STATE", manager, once);
	}

	@Test
	void takeBack_versionDiffers_409() throws Exception {
		Accepted accepted = releasedBy(admin, "Take Back Version");

		assertNothingStored(409, "CONCURRENT_MODIFICATION", accepted.leadId(), () -> restoreLeadPhone(manager, accepted.leadId(),
				with(leadPhoneRestoration(accepted.proofId()), "landlordVersion", 99)));
	}

	/** Who works the lead, or typed a contact since the release: one row of the log for each, however often they try. */
	@Test
	void takeBack_excluded_403_logged() throws Exception {
		Accepted accepted = releasedBy(admin, "Take Back Excluded");
		contactChanged(manager, accepted.leadId(), NEW_NAME, null);
		TestUser both = staff("Take Back Assignee", "SALE", "SALES_MANAGER");
		fixture.checklists().reassign(leader, accepted.leadId(), both);

		for (TestUser caller : List.of(manager, both)) {
			for (int i = 0; i < 2; i++) {
				assertRefused(403, "OWNER_CHECK_NOT_ALLOWED",
						restoreLeadPhone(caller, accepted.leadId(), leadPhoneRestoration(accepted.proofId())));
			}
			Map<String, Object> row = jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action = ? and"
					+ " user_id = ?", accepted.leadId(), DENIED, caller.userId());
			assertEquals(accepted.record(), row.get("party_id"));
			assertEquals(proofRow(accepted.proofId()).get("intake_id"), row.get("intake_id"));
		}
		assertEquals("CONTACT_CHANGED", lastHistory(accepted.record()).get("type"));
	}

	/** Evidence that waits speaks for its lead too: the answer is what the read of the landlord says without an acceptance. */
	@Test
	void takeBack_waitingEvidence_ok() throws Exception {
		Accepted accepted = accepted("Take Back Accepted");
		String waiting = selectedHouse("Take Back Waiting").leadId();
		String proof = paperOwners().waiting(intakeId(waiting), accepted.record());
		leadPhone(waiting, accepted.phone());
		phoneReleased(admin, accepted.leadId());
		assertEquals(List.of(waiting), droppedLeads(accepted.record()));

		Result answer = restoreLeadPhone(manager, waiting, leadPhoneRestoration(proof));

		SurveyApiTestSupport.ok(answer);
		assertEquals(landlordOk(manager, waiting), answer.body());
		assertEquals(waiting, lastHistory(accepted.record()).get("lead_id"));
		assertEquals("LEAD_PHONE_RESTORED", lastHistory(accepted.record()).get("type"));
	}

	// ==================== the limit (7.6) ====================

	private void triedBefore(TestUser user, String leadId, String action, int number) {
		for (int i = 0; i < number; i++) {
			jdbc.update("insert into inventory_access_logs (user_id, lead_id, action, accessed_at) values (?, ?, ?, ?)", user.userId(),
					leadId, action, Timestamp.from(Instant.now().minusSeconds(1800)));
		}
	}

	/** Evidence and contacts together, for one user in an hour; over it nothing about the number is looked up. */
	@Test
	void change_limitWithEvidence_429() throws Exception {
		Accepted accepted = accepted("Contact Limit");
		triedBefore(admin, accepted.leadId(), "LANDLORD_EVIDENCE_TRIED", 14);
		triedBefore(admin, accepted.leadId(), TRIED, 15);
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), null, null));
		assertEquals(16, accessRows(accepted.leadId(), TRIED), "a refused one counts");
		ports.reset();

		assertNotChanged(429, "LANDLORD_EVIDENCE_LIMIT", accepted, contact(accepted.proofId(), null, recordPhone()));

		assertEquals(0, ports.calls());
		assertEquals(16, accessRows(accepted.leadId(), TRIED));
		SurveyApiTestSupport.ok(changeContact(manager, accepted.leadId(), contact(accepted.proofId(), NEW_NAME, null)));
	}

	/** What a manager mistypes on a lead uses up nothing of its assignee. */
	@Test
	void change_blocksNoSale() throws Exception {
		Accepted accepted = accepted("Contact Blocks Nobody");
		triedBefore(admin, accepted.leadId(), TRIED, 11);
		assertNotChanged(400, "LANDLORD_UNCHANGED", accepted, contact(accepted.proofId(), null, null));
		paperOwners().cancel(accepted.proofId(), Instant.now());
		jdbc.update("update inventory_intakes set status = 'DRAFT', version = version + 1 where id = ?", intakeId(accepted.leadId()));

		recorded(accepted.leadId(), NAME, recordPhone());

		assertEquals(1, attempts(accepted.leadId()));
	}

	// ==================== two at once ====================

	/** Another connection writes the number without the lock of numbers: the index has the last word, and answers as the guard. */
	@Test
	void change_indexViolation_409() throws Exception {
		Accepted accepted = accepted("Contact Index");
		Accepted other = accepted("Contact Index Other");
		String phone = recordPhone();
		Map<String, Object> body = contact(accepted.proofId(), NEW_NAME, phone);
		List<Object> before = storedOf(accepted.leadId());
		Future<Result> change;
		try (Hold held = new Hold(() -> jdbc.update("update landlord_parties set recheck_since = ?, pending_phone = ?,"
				+ " pending_phone_by_user_id = ? where id = ?", Timestamp.from(Instant.now()), phone, manager.userId(), other.record()))) {
			change = executor.submit(() -> changeContact(admin, accepted.leadId(), body));
			awaitWaiters(1);
		}

		Result answer = change.get();

		SurveyApiTestSupport.assertError(answer, 409, TAKEN, "phone");
		assertEquals(before, storedOf(accepted.leadId()));
		assertEquals(accepted.record(), logRow(accepted.leadId(), TAKEN).get("party_id"));
	}

	/** Who holds the lock of the number may be about to write it. */
	@Test
	void change_numberLocked_409() throws Exception {
		Accepted accepted = accepted("Contact Number Lock");
		String phone = recordPhone();
		try (Hold held = numberHeld(phone)) {
			assertNotChanged(409, "CONCURRENT_MODIFICATION", accepted, contact(accepted.proofId(), null, phone));
		}
		contactChanged(admin, accepted.leadId(), null, phone);
	}

	/** Evidence with the waiting number is the same landlord's, and nobody accepts it before the recheck (4.5). */
	@Test
	void record_pendingPhone_sameRecord() throws Exception {
		Accepted accepted = accepted("Contact Pending Evidence");
		String pending = recordPhone();
		contactChanged(admin, accepted.leadId(), null, pending);
		Map<String, Object> record = party(accepted.record());
		String lead = selectedHouse("Contact Pending Evidence Lead").leadId();

		recorded(lead, NAME, pending);

		assertEquals(accepted.record(), partyOf(lead));
		assertEquals(record, party(accepted.record()));
		assertRefused(409, "LANDLORD_RECHECK_PENDING", accept(manager, lead, meeting(checkContextOk(manager, lead))));
	}

	// ==================== every command of a manager about the contact ====================

	/** A command about the contact of the landlord of this evidence, sent with what a manager would have read just now. */
	private interface ContactCommand {
		Result send(TestUser caller, String leadId, String proofId) throws Exception;
	}

	private Map<String, ContactCommand> commands() {
		Map<String, ContactCommand> commands = new LinkedHashMap<>();
		commands.put("contact", (caller, leadId, proofId) -> changeContact(caller, leadId,
				contact(proofId, "Nguyễn Thị Số " + "ABCDEFGHIJ".charAt(SEQUENCE.incrementAndGet() % 10), null)));
		commands.put("phone-release", (caller, leadId, proofId) -> releasePhone(caller, leadId, phoneRelease(proofId)));
		commands.put(RESTORATION, (caller, leadId, proofId) -> restoreLeadPhone(caller, leadId, leadPhoneRestoration(proofId)));
		return commands;
	}

	/** The record waits for a recheck, and the number of the lead was taken away by somebody who sends no command here. */
	private Accepted waitingForRecheck(String text) throws Exception {
		Accepted accepted = accepted(text);
		paperOwners().leadPhoneDropped(accepted.record(), accepted.leadId(), sale.userId());
		paperOwners().recheck(accepted.record(), Instant.now().minusSeconds(1800));
		return accepted;
	}

	/** The same body as the managers' read right after, and one row of the log for it (P6-D27). */
	@Test
	void contactCommands_answerAsTheRead() throws Exception {
		for (Map.Entry<String, ContactCommand> command : commands().entrySet()) {
			Accepted accepted = waitingForRecheck("Contact Answer");
			int reads = accessRows(accepted.leadId(), "LANDLORD_READ");

			Result answer = command.getValue().send(admin, accepted.leadId(), accepted.proofId());

			SurveyApiTestSupport.ok(answer);
			assertEquals(List.of("no-store"), answer.response().headers().allValues("Cache-Control"));
			assertEquals(reads + 1, accessRows(accepted.leadId(), "LANDLORD_READ"), command.getKey());
			assertEquals(landlordOk(admin, accepted.leadId()), answer.body(), command.getKey());

			TestUser both = staff("Contact Assignee Manager", "SALE", "SALES_MANAGER");
			fixture.checklists().reassign(leader, accepted.leadId(), both);
			paperOwners().phone(accepted.record(), accepted.phone());
			Result own = command.getValue().send(both, accepted.leadId(), accepted.proofId());
			if (OF_A_CHECKER.contains(command.getKey())) {
				assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", own);
				continue;
			}
			SurveyApiTestSupport.ok(own);
			assertTrue(own.body().path("managed").isNull(), "who works the lead reads what its assignee reads: " + own.rawBody());
		}
	}

	/** Without an acceptance there is no landlord to speak of, and the answer is that of an unknown lead. */
	@Test
	void contactCommands_noEvidence_404() throws Exception {
		Passed onAccount = house(unique("Contact Account Lead"));
		String proof = onAccountPath(() -> {
			checked(onAccount, owner());
			return proofInForce(onAccount.leadId());
		});
		Accepted elsewhere = accepted("Contact Elsewhere");
		String waitingLead = selectedHouse("Contact Waiting Lead").leadId();
		String waiting = paperOwners().waiting(intakeId(waitingLead), elsewhere.record());
		for (Map.Entry<String, ContactCommand> command : commands().entrySet()) {
			Map<String, Object> record = party(elsewhere.record());
			Result onWaiting = command.getValue().send(admin, waitingLead, waiting);
			if (RESTORATION.equals(command.getKey())) {
				assertRefused(409, "LANDLORD_RECHECK_STATE", onWaiting);
			} else {
				assertRefused(404, "NOT_FOUND", onWaiting);
			}
			for (String named : List.of(elsewhere.proofId(), waiting)) {
				assertRefused(404, "NOT_FOUND", command.getValue().send(admin, onAccount.leadId(), named));
			}
			assertEquals(record, party(elsewhere.record()), command.getKey());
		}
		assertRefused(404, "NOT_FOUND", changeContact(admin, onAccount.leadId(),
				with(contact(elsewhere.proofId(), NEW_NAME, null), "proofId", proof)));
	}

	/** Evidence of the same landlord, accepted on another lead, is not this lead's to speak with. */
	@Test
	void contactCommands_proofOfAnotherLead_404() throws Exception {
		Accepted accepted = waitingForRecheck("Contact Own Lead");
		Accepted other = acceptedOf(accepted.record(), accepted.phone(), "Contact Other Lead");
		for (Map.Entry<String, ContactCommand> command : commands().entrySet()) {
			List<Object> before = storedOf(accepted.leadId());

			assertRefused(404, "NOT_FOUND", command.getValue().send(admin, accepted.leadId(), other.proofId()));

			assertEquals(before, storedOf(accepted.leadId()), command.getKey());
		}
	}
}
