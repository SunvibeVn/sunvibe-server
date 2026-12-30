package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An acceptance that named the wrong person is cancelled (property-create paper-owner spec 4.4; property-create BR-28), with
 * the switch on. Who may do it: {@link PaperCheckApiPostgresTest}, over every path of a check. Needs Docker.
 */
class PaperCancellationApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Hủy";

	@Override
	String phonePrefix() {
		return "0859";
	}

	/** Evidence of this number that the manager has accepted; answers the lead. */
	private String checked(String text, String phone) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, phone);
		accepted(manager, lead);
		return lead;
	}

	private Map<String, Object> proof(String proofId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proofId);
	}

	private void assertNotCancelled(int status, String code, String leadId, Map<String, Object> body, String... fields) throws Exception {
		assertNothingStored(status, code, leadId, () -> cancelPaper(manager, leadId, body), fields);
	}

	/** Whoever accepted it is the one who knows that it was wrong. */
	@Test
	void cancel_byWhoeverAccepted_ok() throws Exception {
		String lead = checked("Cancel Own", recordPhone());
		String proof = proofInForce(lead);
		Map<String, Object> before = proof(proof);
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));

		Result answer = cancelPaper(manager, lead, body);

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		assertEquals("DRAFT", answer.body().path("status").asString(), answer.rawBody());
		assertEquals("NONE", answer.body().path("paperOwner").path("state").asString());
		assertTrue(answer.body().path("version").asLong() > (Long) body.get("expectedVersion"), answer.rawBody());
		Map<String, Object> stored = proof(proof);
		assertNotNull(stored.get("cancelled_at"));
		assertEquals(manager.userId(), stored.get("cancelled_by_user_id"));
		assertEquals(body.get("basis"), stored.get("cancel_basis"));
		assertEquals(stored.get("cancelled_at"), stored.get("voided_at"));
		for (String fact : List.of("owner_check", "owner_check_at", "owner_check_by_user_id", "owner_check_basis", "confirmed_at",
				"check_method", "lead_sent_by", "statement_version")) {
			assertEquals(before.get(fact), stored.get(fact), fact);
		}
		assertRefused(409, "OWNER_PROOF_REQUIRED", createTarget(lead, null));
	}

	/** The next Sale starts anew: the number is free, and the history says why. */
	@Test
	void cancel_lastAcceptance_recordDiscarded() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel Last", phone);
		String record = partyOf(lead);
		String proof = proofInForce(lead);

		paperCancelled(admin, lead);

		assertNull(party(record).get("checked_at"));
		assertNotNull(party(record).get("discarded_at"));
		assertEquals(List.of(), recordsWith(phone));
		assertEquals(List.of("CREATED", "ACCEPTED", "ACCEPTANCE_CANCELLED", "DISCARDED"), historyOf(record));
		Map<String, Object> entry = jdbc.queryForMap("select * from landlord_party_history where party_id = ? and type ="
				+ " 'ACCEPTANCE_CANCELLED'", record);
		assertEquals(proof, entry.get("proof_id"));
		assertEquals(lead, entry.get("lead_id"));
		assertEquals(admin.userId(), entry.get("actor_user_id"));
		assertEquals("The call reached another person", entry.get("basis"));
		recorded(lead, NAME, phone);
		assertNotEquals(record, partyOf(lead));
		accepted(manager, lead);
	}

	/** Nobody uses the record any more, but evidence of another lead waits for it: it is recorded again, with a number. */
	@Test
	void cancel_afterRelease_otherLeadWaiting() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel After Release", phone);
		String record = partyOf(lead);
		String waiting = selectedHouse("Cancel After Release Waiting").leadId();
		recorded(waiting, NAME, phone);
		assertEquals(record, partyOf(waiting));
		phoneReleased(admin, lead);

		paperCancelled(manager, lead);

		Map<String, Object> party = party(record);
		for (String gone : List.of("phone", "checked_at", "recheck_since", "pending_name", "pending_phone", "discarded_at")) {
			assertNull(party.get(gone), gone);
		}
		assertRefused(409, "LANDLORD_PHONE_DIFFERS", accept(manager, waiting, meeting(checkContextOk(manager, waiting))));
		recorded(waiting, NAME, phone);
		assertEquals(record, partyOf(waiting));
		accepted(manager, waiting);
	}

	/** Somebody independent checked the contact itself since, so it is verified without any acceptance (P6-D26). */
	@Test
	void cancel_afterRecheck_staysVerified() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel After Recheck", recordPhone());
		String record = partyOf(lead);
		contactChanged(admin, lead, null, phone);
		contactRechecked(manager, lead, "NEW_CONTACT");
		Map<String, Object> before = party(record);

		paperCancelled(manager, lead);

		assertEquals(before, party(record));
		assertNotNull(before.get("checked_at"));
		assertEquals("ACCEPTANCE_CANCELLED", lastHistory(record).get("type"));
		recorded(lead, NAME, phone);
		assertEquals(record, partyOf(lead), "a landlord that was checked is never let go");
	}

	/** Nobody speaks for the landlord any more who could end the wait, so it ends here, and both numbers are free. */
	@Test
	void cancel_changedAgainAfterRecheck_waitEnds() throws Exception {
		String checkedPhone = recordPhone();
		String waitingPhone = recordPhone();
		String lead = checked("Cancel Changed Again", recordPhone());
		String record = partyOf(lead);
		contactChanged(admin, lead, null, checkedPhone);
		contactRechecked(manager, lead, "NEW_CONTACT");
		contactChanged(admin, lead, null, waitingPhone);

		paperCancelled(manager, lead);

		for (String column : List.of("checked_at", "recheck_since", "pending_phone")) {
			assertNull(party(record).get(column), column);
		}
		assertNotNull(party(record).get("discarded_at"));
		for (String phone : List.of(checkedPhone, waitingPhone)) {
			String next = selectedHouse("Cancel Changed Again Next").leadId();
			recorded(next, NAME, phone);
			acceptedRightNow(manager, next);
			assertNotEquals(record, partyOf(next));
		}
	}

	/** A check of the contact speaks for what it left alone: once the record fell out of use, only a new acceptance verifies it. */
	@Test
	void cancel_acceptedAfterTheRecordFellOutOfUse_nothingIsVerified() throws Exception {
		String checkedPhone = recordPhone();
		String lead = checked("Cancel Out Of Use", recordPhone());
		String record = partyOf(lead);
		contactChanged(admin, lead, null, checkedPhone);
		contactRechecked(manager, lead, "NEW_CONTACT");
		String next = selectedHouse("Cancel Out Of Use Next").leadId();
		recorded(next, "Nguyễn Thị Sau", checkedPhone);
		assertEquals(record, partyOf(next));
		contactChanged(admin, lead, null, recordPhone());
		paperCancelled(manager, lead);
		assertNull(party(record).get("checked_at"));
		assertNull(party(record).get("discarded_at"), "evidence waits");

		acceptedRightNow(manager, next);
		assertEquals("Nguyễn Thị Sau", party(record).get("full_name"));
		paperCancelled(manager, next);

		assertNull(party(record).get("checked_at"));
		assertNotNull(party(record).get("discarded_at"));
		String later = selectedHouse("Cancel Out Of Use Later").leadId();
		recorded(later, NAME, checkedPhone);
		assertNotEquals(record, partyOf(later));
	}

	/** Another acceptance speaks for the landlord, so somebody can still check the contact that waits. */
	@Test
	void cancel_changedAgain_otherAcceptanceLeft_waits() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel Waits First", phone);
		String other = checked("Cancel Waits Second", phone);
		contactChanged(admin, lead, null, recordPhone());
		contactRechecked(manager, lead, "NEW_CONTACT");
		contactChanged(admin, lead, null, recordPhone());
		Map<String, Object> before = party(partyOf(lead));

		paperCancelled(manager, lead);

		assertEquals(before, party(partyOf(other)));
		contactRechecked(manager, other, "NEW_CONTACT");
	}

	/** What a manager typed over the acceptance waits for a landlord without a number, and stays refused when that one is cancelled. */
	@Test
	void cancel_afterCorrectionAndRelease_acceptRefused() throws Exception {
		String lead = checked("Cancel After Both", recordPhone());
		String record = partyOf(lead);
		String accepted = proofInForce(lead);
		corrected(admin, lead);
		Map<String, Object> body = with(phoneRelease(accepted), "deadEndConfirmed", true);
		SurveyApiTestSupport.ok(releasePhone(admin, lead, body));

		SurveyApiTestSupport.ok(cancelPaper(manager, lead,
				cancellation(accepted, (Long) party(record).get("version"), versionOf(manager, lead))));

		assertNull(party(record).get("recheck_since"));
		assertNull(party(record).get("discarded_at"));
		assertRefused(409, "LANDLORD_PHONE_DIFFERS", accept(manager, lead, meeting(checkContextOk(manager, lead))));
		paperRefused(manager, lead, "OTHER");
		assertNotNull(party(record).get("discarded_at"));
	}

	/** One landlord, two homes: the other acceptance goes on, and it verifies the contact from its own time. */
	@Test
	void cancel_otherAcceptanceLeft_staysVerified() throws Exception {
		String phone = recordPhone();
		String first = checked("Cancel Verified First", phone);
		String second = checked("Cancel Verified Second", phone);
		String record = partyOf(first);
		Object secondAt = evidenceInForce(second).get("owner_check_at");
		assertEquals(evidenceInForce(first).get("owner_check_at"), party(record).get("checked_at"));

		paperCancelled(manager, first);

		assertEquals(secondAt, party(record).get("checked_at"));
		assertNull(party(record).get("discarded_at"));
	}

	@Test
	void cancel_otherPropertyStays() throws Exception {
		String phone = recordPhone();
		String first = checked("Cancel Other First", phone);
		String second = checked("Cancel Other Second", phone);
		Map<String, Object> record = party(partyOf(first));
		Map<String, Object> evidence = evidenceInForce(first);
		Map<String, Object> row = intakeRow(first);

		paperCancelled(manager, second);

		assertEquals(evidence, evidenceInForce(first));
		assertEquals(row, intakeRow(first));
		assertEquals(record, party(partyOf(first)), "the earlier acceptance verifies it as before (P4-D9)");
		JsonNode block = blockOk(sale, first);
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
	}

	/** Whoever typed a contact cannot be the one who verifies it, also when nobody else's check is left. */
	@Test
	void cancel_onlyTypersAcceptanceLeft_notVerified() throws Exception {
		for (String part : List.of("created_by_user_id", "name_by_user_id", "phone_by_user_id")) {
			String phone = recordPhone();
			String lead = checked("Cancel Typer", phone);
			String record = partyOf(lead);
			String typers = paperOwners().accepted(intakeId(selectedHouse("Cancel Typer Other").leadId()), record,
					Instant.now().minusSeconds(3600));
			TestUser typer = staff("Cancel Typer", "SALES_MANAGER");
			jdbc.update("update landlord_parties set " + part + " = ? where id = ?", typer.userId(), record);
			jdbc.update("update inventory_owner_proofs set owner_check_by_user_id = ? where id = ?", typer.userId(), typers);

			paperCancelled(manager, lead);

			assertNull(party(record).get("checked_at"), part);
			assertNull(party(record).get("discarded_at"), "it is used still: " + part);
		}
	}

	/** A record that nothing accepted names any more takes the name of the next evidence, so whoever read it before reads again. */
	@Test
	void cancel_recordNoLongerUsed_checkerReadsAgain() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel Last Use", phone);
		String record = partyOf(lead);
		String typersLead = selectedHouse("Cancel Last Use Typer").leadId();
		String typers = paperOwners().accepted(intakeId(typersLead), record, Instant.now().minusSeconds(3600));
		TestUser typer = staff("Cancel Last Typer", "SALES_MANAGER");
		jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), record);
		jdbc.update("update inventory_owner_proofs set owner_check_by_user_id = ? where id = ?", typer.userId(), typers);
		paperCancelled(manager, lead);
		String third = selectedHouse("Cancel Last Use Third").leadId();
		recorded(third, "Trần Văn Khác", phone);
		JsonNode context = checkContextOk(admin, third);
		assertEquals(NAME, context.path("nameAfterCheck").asString());

		paperCancelled(manager, typersLead);

		assertNothingStored(409, "CONCURRENT_MODIFICATION", third, () -> accept(admin, third, meeting(context)));
		JsonNode readAgain = checkContextOk(admin, third);
		assertEquals("Trần Văn Khác", readAgain.path("nameAfterCheck").asString());
		SurveyApiTestSupport.ok(accept(admin, third, meeting(readAgain)));
		assertEquals("Trần Văn Khác", party(record).get("full_name"));
	}

	/** Two flats, and the Sale chose the other one since: that acceptance is dead already, and the row goes on. */
	@Test
	void cancel_deadProof_rowUnchanged() throws Exception {
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Cancel Dead"), "P101", "P102");
		String lead = parts.leadId();
		selected(lead, List.of(parts.spaceIds().getFirst()));
		recorded(lead, NAME, recordPhone());
		accepted(manager, lead);
		String dead = proofInForce(lead);
		selected(lead, List.of(parts.spaceIds().getLast()));
		Map<String, Object> voided = proof(dead);
		assertNotNull(voided.get("voided_at"));
		JsonNode context = checkContextOk(manager, lead);
		assertEquals(dead, context.path("proofId").asString());
		recorded(lead, NAME, recordPhone());
		Map<String, Object> row = intakeRow(lead);
		String waiting = proofInForce(lead);

		SurveyApiTestSupport.ok(cancelPaper(manager, lead,
				cancellation(dead, context.path("landlordVersion").asLong(), (Long) row.get("version"))));

		assertEquals(row, intakeRow(lead));
		assertEquals(waiting, proofInForce(lead));
		assertNotNull(proof(dead).get("cancelled_at"));
		assertEquals(voided.get("voided_at"), proof(dead).get("voided_at"));
		assertNotNull(party(voided.get("party_id")).get("discarded_at"));
	}

	/** A home that exists is corrected, not cancelled (BR-28, BR-29). */
	@Test
	void cancel_beforeCompletion_only() throws Exception {
		Passed completed = house(unique("Cancel Completed"));
		onAccountPath(() -> createdHouse(completed, owner()));
		String record = paperOwners().record(recordPhone());
		paperOwners().paperResult(completed.leadId(), record, Instant.now().minusSeconds(3600));
		assertNotCancelled(409, "INTAKE_STATE", completed.leadId(), cancellation(checkContextOk(manager, completed.leadId())));

		String open = checked("Cancel Named By Completed", recordPhone());
		jdbc.update("update inventory_intakes set proof_id = ? where id = ?", proofInForce(open), intakeId(completed.leadId()));
		assertNotCancelled(409, "INTAKE_STATE", open, cancellation(checkContextOk(manager, open)));
	}

	/** Two leads for one home, decided so: whoever worked the other one gains or loses by this acceptance too (spec 5.2). */
	@Test
	void cancel_byWorkerOfOtherSide_403() throws Exception {
		TestUser worker = staff("Cancel Other Worker", "SALES_MANAGER");
		Passed home = house(unique("Cancel Origin"));
		onAccountPath(() -> createdHouse(home, owner()));
		String property = (String) intakeRow(home.leadId()).get("result_property_id");
		workedOn(home.leadId(), worker);
		String rival = selectedHouse("Cancel Rival").leadId();
		workedOn(rival, worker);

		String onProperty = checked("Cancel Side Property", recordPhone());
		decidedCase(onProperty, property, null, "SAME_ASSET");
		String named = checked("Cancel Side Named", recordPhone());
		decidedCase(named, null, rival, "SAME_ASSET");
		String candidate = checked("Cancel Side Candidate", recordPhone());
		decidedCase(rival, null, candidate, "SAME_ASSET");
		for (String lead : List.of(onProperty, named, candidate)) {
			// The candidate waits for an intake that has no result, so its check context is closed to the worker too
			TestUser reader = lead.equals(candidate) ? manager : worker;
			assertNothingStored(403, "CASE_NOT_ALLOWED", lead,
					() -> cancelPaper(worker, lead, cancellation(checkContextOk(reader, lead))));
			assertEquals(1, accessRows(lead, DENIED));
			paperCancelled(manager, lead);
		}

		String different = checked("Cancel Side Different", recordPhone());
		decidedCase(different, null, rival, "DIFFERENT_ASSET");
		paperCancelled(worker, different);
	}

	/** Also whoever visited for an earlier survey of the other lead; and a home that cannot be read frees nobody (spec 5.2). */
	@Test
	void cancel_earlierSurveyorOfOtherSide_403() throws Exception {
		Passed first = selectedHouse("Cancel Side Survey");
		TestUser visitor = staff("Cancel Side Visitor", "SALES_MANAGER");
		jdbc.update("update survey_checklist_submissions set visit_performed_by = ? where checklist_id = ?", visitor.userId(),
				first.checklistId());
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed second = fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("Cancel Side Survey"), "A1");
		selected(second.leadId(), second.spaceIds());
		String surveyed = checked("Cancel Side Surveyed", recordPhone());
		decidedCase(surveyed, null, second.leadId(), "SAME_ASSET");
		assertNothingStored(403, "CASE_NOT_ALLOWED", surveyed,
				() -> cancelPaper(visitor, surveyed, cancellation(checkContextOk(visitor, surveyed))));
		paperCancelled(manager, surveyed);

		String gone = checked("Cancel Side Gone", recordPhone());
		decidedCase(gone, UNKNOWN_ID, null, "SAME_ASSET");
		assertNotCancelled(403, "CASE_NOT_ALLOWED", gone, cancellation(checkContextOk(manager, gone)));
	}

	/** A decision that this lead and a home, or another lead, are one asset or two. */
	private void decidedCase(String leadId, String propertyIdOrNull, String otherLeadOrNull, String outcome) {
		String intake = intakeId(leadId);
		String other = otherLeadOrNull == null ? null : intakeId(otherLeadOrNull);
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, candidate_intake_id, pair_key,"
						+ " scope_hash, candidate_scope_hash, signal, status, outcome, proceeding_intake_id, decided_at, created_at)"
						+ " values (?, ?, ?, ?, ?, 'scope', ?, ?, 'DECIDED', ?, ?, ?, ?)", ids.generateId(), intake, propertyIdOrNull,
				other, "P:" + ids.generateId(), other == null ? null : "scope", other == null ? "ADDRESS" : "INTAKE", outcome,
				other != null && outcome.equals("SAME_ASSET") ? intake : null, now, now);
	}

	@Test
	void cancel_undecidedCase_closes() throws Exception {
		String lead = checked("Cancel Open Case", recordPhone());
		Passed home = house(unique("Cancel Case Home"));
		onAccountPath(() -> createdHouse(home, owner()));
		String id = ids.generateId();
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash, signal, status,"
						+ " created_at) values (?, ?, ?, ?, 'scope', 'ADDRESS', 'OPEN', ?)", id, intakeId(lead),
				intakeRow(home.leadId()).get("result_property_id"), "P:" + id, Timestamp.from(Instant.now()));
		jdbc.update("update inventory_intakes set status = 'CASE_OPEN' where id = ?", intakeId(lead));

		assertEquals("DRAFT", paperCancelled(manager, lead).path("status").asString());

		assertEquals("CLOSED", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class, id));
		assertEquals("DRAFT", intakeRow(lead).get("status"));
	}

	@Test
	void cancel_gateClosedAndSwitchedOff_ok() throws Exception {
		String lead = checked("Cancel On Hold", recordPhone());
		hold(lead);
		ports.paperPath(false);

		assertFalse(checkContextOk(manager, lead).path("gateReady").asBoolean(true));
		paperCancelled(manager, lead);
	}

	@Test
	void cancel_secondTime_409() throws Exception {
		String lead = checked("Cancel Twice", recordPhone());
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));
		SurveyApiTestSupport.ok(cancelPaper(manager, lead, body));

		assertNotCancelled(409, "INTAKE_STATE", lead, body);
	}

	/** Evidence that was never accepted is refused, not cancelled. */
	@Test
	void cancel_neverAccepted_409() throws Exception {
		String lead = selectedHouse("Cancel Waiting").leadId();
		recorded(lead, NAME, recordPhone());
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));
		assertNotCancelled(409, "INTAKE_STATE", lead, body);

		paperRefused(manager, lead, "OTHER");
		assertNotCancelled(409, "INTAKE_STATE", lead, body);
	}

	@Test
	void cancel_staleVersions_409() throws Exception {
		String lead = checked("Cancel Stale", recordPhone());
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));

		for (String version : List.of("expectedVersion", "landlordVersion")) {
			for (int step : List.of(-1, 1)) {
				assertNotCancelled(409, "CONCURRENT_MODIFICATION", lead, with(body, version, (Long) body.get(version) + step));
			}
		}
		SurveyApiTestSupport.ok(cancelPaper(manager, lead, body));
	}

	@Test
	void cancel_otherLeadsProof_404() throws Exception {
		String lead = checked("Cancel Mine", recordPhone());
		String elsewhere = proofInForce(checked("Cancel Foreign", recordPhone()));
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));

		assertNotCancelled(404, "NOT_FOUND", lead, with(body, "proofId", elsewhere));
		assertNotCancelled(404, "NOT_FOUND", lead, with(body, "proofId", UNKNOWN_ID));
	}

	@Test
	void cancel_excludedCaller_403_logged() throws Exception {
		String lead = checked("Cancel Excluded", recordPhone());
		Map<String, Object> body = cancellation(checkContextOk(manager, lead));
		TestUser worker = staff("Cancel Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		for (int i = 0; i < 2; i++) {
			assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", lead, () -> cancelPaper(worker, lead, body));
		}

		assertEquals(1, accessRows(lead, DENIED));
	}

	/** The checker who cancels has worked nothing on the lead: they may check what is recorded next (I-4). */
	@Test
	void cancel_writesNoEvent() throws Exception {
		String lead = checked("Cancel Quiet", recordPhone());
		String events = "select count(*) from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id where i.lead_id = ?";
		int before = count(events, lead);

		paperCancelled(manager, lead);

		assertEquals(before, count(events, lead));
	}

	// ==================== after a stop of every home ====================

	private int stopsInHistory(String record) {
		return (int) historyOf(record).stream().filter("STOPPED"::equals).count();
	}

	/** A cancellation is no word of the landlord: what they stopped stays stopped. */
	@Test
	void cancel_ofStoppedLandlord_staysStopped() throws Exception {
		String phone = recordPhone();
		String lead = checked("Cancel Stopped", phone);
		checked("Cancel Stopped Other", phone);
		String record = partyOf(lead);
		String proof = proofInForce(lead);
		everyHomeStopped(manager, lead, proof);

		SurveyApiTestSupport.ok(cancelPaper(manager, lead, cancellation(proof, (Long) party(record).get("version"),
				versionOf(manager, lead))));

		assertEquals("STOPPED", party(record).get("state"));
		assertEquals(1, party(record).get("stops"));
		assertEquals(1, stopsInHistory(record));
	}

	/** The one acceptance since the stop named the wrong person: the stop goes on, and evidence that waits since is still good. */
	@Test
	void cancel_ofTheFirstAcceptanceAfterAStop_stoppedAgain() throws Exception {
		String phone = recordPhone();
		String before = checked("Cancel Before The Stop", phone);
		String record = partyOf(before);
		everyHomeStopped(manager, before, proofInForce(before));
		String after = selectedHouse("Cancel After The Stop").leadId();
		recorded(after, NAME, phone);
		acceptedRightNow(manager, after);
		String waiting = selectedHouse("Cancel Beside The Stop").leadId();
		recorded(waiting, NAME, phone);
		assertEquals("ACTIVE", party(record).get("state"));

		paperCancelled(manager, after);

		assertEquals("STOPPED", party(record).get("state"));
		assertEquals(1, party(record).get("stops"), "the landlord said nothing new");
		assertEquals(1, stopsInHistory(record));
		acceptedRightNow(manager, waiting);
		assertEquals("ACTIVE", party(record).get("state"));

		String again = selectedHouse("Cancel Second After The Stop").leadId();
		recorded(again, NAME, phone);
		acceptedRightNow(manager, again);
		paperCancelled(manager, again);
		assertEquals("ACTIVE", party(record).get("state"), "another acceptance since the stop remains");
	}

	/** A home that exists is corrected or withdrawn; that its evidence has ended opens no other way. */
	@Test
	void cancel_usedByCompletion_409() throws Exception {
		for (String scope : List.of("PROPERTY", "LANDLORD")) {
			Passed passed = house(unique("Cancel Used"));
			completedOnPaper(passed, NAME, recordPhone());
			String lead = passed.leadId();
			String proof = (String) intakeRow(lead).get("proof_id");
			if ("PROPERTY".equals(scope)) {
				homeWithdrawn(manager, lead);
			} else {
				everyHomeStopped(manager, lead, proof);
			}

			assertNotCancelled(409, "INTAKE_STATE", lead, cancellation(proof, (Long) party(proofRow(proof).get("party_id"))
					.get("version"), versionOf(manager, lead)));
		}
	}
}
