package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.ScopeHash;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/** Evidence on paper through the repository of owner proofs (property-create paper-owner spec 4.3, 8.4). Needs Docker. */
class PaperProofPostgresTest extends IntakeApiTestBase {

	/** What only the proof of an account fills. */
	private static final Set<String> ACCOUNT_COLUMNS = Set.of("request_id", "user_id", "sign_in_losses", "phrase_hash",
			"phrase_expires_at");

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private LandlordPartyDomainRepository parties;

	@Autowired
	private OwnerWithdrawalDomainRepository withdrawals;

	@Override
	String phonePrefix() {
		return "0834";
	}

	private Map<String, Object> stored(String proofId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proofId);
	}

	private void assertUnchangedBySave(String proofId, String partyId, Set<String> filled) {
		Map<String, Object> before = stored(proofId);
		OwnerProof read = proofs.findById(proofId).orElseThrow();
		assertTrue(read.isPaper());
		assertEquals(OwnerRef.party(partyId), read.owner());

		proofs.save(read);

		assertEquals(before, stored(proofId));
		before.forEach((column, value) -> {
			if (value != null) {
				filled.add(column);
			}
		});
	}

	/** An account command that saves a proof it read keeps every column of the other kind, in each state a proof can have. */
	@Test
	void save_paperProof_everyColumnUnchanged() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique("Paper Columns"));
		createdHouse(passed, owner());
		String party = paper.record(recordPhone());
		String intake = (String) intakeRow(passed.leadId()).get("id");
		Instant called = Instant.now().minusSeconds(86_400);
		Set<String> filled = new TreeSet<>();

		String accepted = paper.paperResult(passed.leadId(), party, called);
		assertUnchangedBySave(accepted, party, filled);
		paper.withdraw(accepted, called.plusSeconds(100));
		assertUnchangedBySave(accepted, party, filled);
		String corrected = paper.accepted(intake, party, called.plusSeconds(200));
		paper.correct(corrected, called.plusSeconds(300));
		assertUnchangedBySave(corrected, party, filled);
		String cancelled = paper.accepted(intake, party, called.plusSeconds(400));
		paper.cancel(cancelled, called.plusSeconds(500));
		assertUnchangedBySave(cancelled, party, filled);
		String waiting = paper.waiting(intake, party);
		assertUnchangedBySave(waiting, party, filled);
		Timestamp later = Timestamp.from(Instant.now());
		jdbc.update("update inventory_owner_proofs set owner_check = 'REFUSED', refusal_reason = 'OTHER_PERSON', voided_at = ?,"
						+ " lead_sent_by = 'NOT_ASKED', owner_check_by_user_id = ?, owner_check_basis = 'A stranger answered',"
						+ " owner_check_at = ?, typed_cleared_at = ? where id = ?", later, manager.userId(), later, later, waiting);
		assertUnchangedBySave(waiting, party, filled);

		Set<String> never = new TreeSet<>(stored(waiting).keySet());
		never.removeAll(filled);
		assertEquals(new TreeSet<>(ACCOUNT_COLUMNS), never, "every other column held a value in one of the states");
	}

	/** What staff record, each column with a value of its own, through the domain and back. */
	@Test
	void recorded_roundTrip_everyColumn() throws Exception {
		Passed passed = house(unique("Paper Recorded"));
		selected(passed.leadId(), passed.spaceIds());
		Map<String, Object> row = intakeRow(passed.leadId());
		String party = paperOwners().record(recordPhone());
		jdbc.update("update landlord_parties set stops = 2 where id = ?", party);
		ProofBinding binding = new ProofBinding(passed.leadId(), (Integer) row.get("intent_cycle"),
				(String) row.get("source_checklist_id"), ScopeHash.of(passed.spaceIds()));
		Instant recordedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		PaperEvidence evidence = new PaperEvidence(party, 2, PaperDocumentType.SALE_CONTRACT, LocalDate.of(2019, 3, 2),
				"HS-2026-00077", "Paper Name", "+84990000077", sale.userId(), recordedAt, null, List.of(), null, null, null, null,
				null, null, null);
		String id = ids.generateId();

		proofs.save(OwnerProof.recorded(id, (String) row.get("id"), binding, evidence));

		OwnerProof read = proofs.findById(id).orElseThrow();
		assertEquals(evidence, read.evidenceOrNull());
		assertEquals(binding, read.getBinding());
		assertTrue(read.isLive(binding, 2));
		Map<String, Object> filled = new TreeMap<>(stored(id));
		filled.values().removeIf(Objects::isNull);
		assertEquals(Set.of("id", "intake_id", "lead_id", "intent_cycle", "checklist_id", "scope_hash", "owner_check",
				"phrase_failed_attempts", "party_id", "party_stops", "document_type", "document_date", "file_reference",
				"name_on_document", "typed_phone", "recorded_by_user_id", "recorded_at"), filled.keySet());
	}

	/** The row of an open intake with one selection. */
	private String openIntake(String text) throws Exception {
		Passed passed = house(unique(text));
		selected(passed.leadId(), passed.spaceIds());
		return (String) intakeRow(passed.leadId()).get("id");
	}

	private String leadOf(String proofId) {
		return (String) stored(proofId).get("lead_id");
	}

	private OwnerProof waitingProof(String intakeId) {
		return proofs.findById(paperOwners().waiting(intakeId, paperOwners().record(recordPhone()))).orElseThrow();
	}

	private void assertReadsBack(OwnerProof proof) {
		proofs.save(proof);

		OwnerProof read = proofs.findById(proof.getId()).orElseThrow();
		assertEquals(proof.evidenceOrNull(), read.evidenceOrNull());
		assertEquals(Arrays.asList(proof.getOwnerCheck(), proof.getConfirmedAt(), proof.getStatementVersion(), proof.getVoidedAt(),
				proof.getOwnerCheckByUserId(), proof.getOwnerCheckBasis(), proof.getOwnerCheckAt()), Arrays.asList(read.getOwnerCheck(),
				read.getConfirmedAt(), read.getStatementVersion(), read.getVoidedAt(), read.getOwnerCheckByUserId(),
				read.getOwnerCheckBasis(), read.getOwnerCheckAt()));
	}

	/** What a checker's commands leave, as the domain says it and as the CHECKs of the table allow it. */
	@Test
	void check_eachState_roundTrip() throws Exception {
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		OwnerProof byCall = waitingProof(openIntake("Check Call"));
		byCall.acceptEvidence(new ContactCheck(now.minusSeconds(60), CheckMethod.CALL, Set.of(CheckNumber.ORIGINAL_DOCUMENT_PHONE,
				CheckNumber.LANDLORD_PHONE), LeadSender.OTHER_NOT_STAFF, "questions-3"), manager.userId(), "Called", now);
		assertReadsBack(byCall);
		assertEquals("LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE", stored(byCall.getId()).get("numbers_used"));
		byCall.cancelAcceptance(leader.userId(), "Another person", now.plusSeconds(5));
		assertReadsBack(byCall);

		OwnerProof inPerson = waitingProof(openIntake("Check Meeting"));
		inPerson.acceptEvidence(new ContactCheck(now, CheckMethod.IN_PERSON, Set.of(), LeadSender.LANDLORD, "questions-3"),
				manager.userId(), "Met at the home", now);
		assertReadsBack(inPerson);

		OwnerProof refused = waitingProof(openIntake("Check Refused"));
		refused.refuseEvidence(PaperRefusalReason.DOCUMENT_MISSING, "NOT_ASKED", manager.userId(), "No paper", now);
		assertReadsBack(refused);
	}

	/** Who made the record, or typed its contact, verifies nothing about it, and neither does a check that was cancelled. */
	@Test
	void firstCheckNotBy_skipsCreatorAndTypers() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		String intake = openIntake("First Check");
		Instant called = Instant.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(86_400);
		paper.cancel(paper.accepted(intake, party, called.minusSeconds(900)), called);
		String byCreator = paper.accepted(intake, party, called);
		String byTyper = paper.accepted(intake, party, called.plusSeconds(100));
		checkedBy(byCreator, leader.userId());
		checkedBy(byTyper, sale.userId());
		Set<String> both = Set.of(leader.userId(), sale.userId());
		assertEquals(Optional.empty(), proofs.firstCheckNotBy(party, both));

		paper.accepted(intake, party, called.plusSeconds(300));
		paper.accepted(intake, party, called.plusSeconds(200));
		paper.waiting(intake, party);

		assertEquals(called.plusSeconds(260), proofs.firstCheckNotBy(party, both).orElseThrow());
		assertEquals(called.plusSeconds(60), proofs.firstCheckNotBy(party, Set.of(sale.userId())).orElseThrow());
	}

	private void checkedBy(String proofId, String userId) {
		jdbc.update("update inventory_owner_proofs set recorded_by_user_id = ?, owner_check_by_user_id = ? where id = ?",
				"01SOMEBODYELSE000000000001", userId, proofId);
	}

	@Test
	void findOnLead_anotherLeadsProof_isNotFound() throws Exception {
		OwnerProof proof = waitingProof(openIntake("On Lead"));
		String otherLead = leadOf(waitingProof(openIntake("On Lead Too")).getId());

		assertEquals(proof.getId(), proofs.findOnLead(leadOf(proof.getId()), proof.getId()).orElseThrow().getId());
		assertTrue(proofs.findOnLead(otherLead, proof.getId()).isEmpty());
	}

	/** A stop anywhere on the record, or on anything of this lead; evidence that was only replaced or cancelled is none. */
	@Test
	void everStopped_eachKind() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant now = Instant.now();
		String party = paper.record(recordPhone());
		String intake = openIntake("Ever Stopped");
		String waiting = paper.waiting(intake, party);
		String lead = leadOf(waiting);
		String cancelled = paper.accepted(intake, party, now.minusSeconds(60));
		paper.cancel(cancelled, now);
		assertFalse(proofs.everStopped(party, lead), "voided and cancelled");

		String otherIntake = openIntake("Ever Stopped Too");
		String elsewhere = paper.accepted(otherIntake, party, now.minusSeconds(60));
		assertFalse(proofs.everStopped(party, lead));
		paper.withdraw(elsewhere, now);
		assertTrue(proofs.everStopped(party, lead), "the record's evidence on another lead");
		String stranger = paper.record(recordPhone());
		assertFalse(proofs.everStopped(stranger, lead));
		assertTrue(proofs.everStopped(stranger, leadOf(elsewhere)), "evidence of another record on this lead");

		String corrected = paper.accepted(openIntake("Ever Corrected"), stranger, now.minusSeconds(60));
		paper.correct(corrected, now);
		assertTrue(proofs.everStopped(stranger, lead));

		TestUser account = owner();
		Passed withdrawn = house(unique("Ever Withdrawn"));
		Issued issued = proved(withdrawn, account);
		String unused = paper.record(recordPhone());
		assertFalse(proofs.everStopped(unused, withdrawn.leadId()));
		assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());
		assertTrue(proofs.everStopped(unused, withdrawn.leadId()), "the account's own withdrawal");

		Passed declined = house(unique("Ever Declined"));
		selected(declined.leadId(), declined.spaceIds());
		Issued asked = issued(declined.leadId(), address(account));
		assertEquals(204, decline(account, asked.requestId(), asked.code()).status());
		assertFalse(proofs.everStopped(unused, declined.leadId()));
	}

	/** The two sources of a lead's stop: what staff recorded, and the end of an account's confirmation on this lead. */
	@Test
	void leadStopTime_eachSource() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		TestUser account = owner();

		Passed own = house(unique("Lead Stop Own"));
		Issued issued = proved(own, account);
		assertStop(null, null, own.leadId());
		assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());
		Instant byAccount = proofs.latestAccountWithdrawal(own.leadId()).orElseThrow();
		assertEquals(jdbc.queryForObject("select withdrawn_at from inventory_owner_proofs where request_id = ?", Timestamp.class,
				issued.requestId()).toInstant(), byAccount);
		assertStop(byAccount, null, own.leadId());

		Passed byStaff = house(unique("Lead Stop Staff"));
		Issued confirmed = proved(byStaff, account);
		paper.withdraw(jdbc.queryForObject("select id from inventory_owner_proofs where request_id = ?", String.class,
				confirmed.requestId()), now.minusSeconds(40));
		assertStop(now.minusSeconds(40), null, byStaff.leadId());
		String row = (String) intakeRow(byStaff.leadId()).get("id");
		paper.withdrawalRecorded(row, now.minusSeconds(20));
		paper.withdrawalRecorded(row, now.minusSeconds(30));
		assertStop(now.minusSeconds(40), now.minusSeconds(20), byStaff.leadId());

		String onPaper = paper.accepted(openIntake("Lead Stop Paper"), paper.record(recordPhone()), now.minusSeconds(60));
		assertTrue(proofs.anyPaperOnLead(leadOf(onPaper)));
		assertFalse(proofs.anyPaperOnLead(byStaff.leadId()));
		paper.withdraw(onPaper, now);
		assertStop(null, null, leadOf(onPaper));

		Passed declined = house(unique("Lead Stop Declined"));
		selected(declined.leadId(), declined.spaceIds());
		Issued asked = issued(declined.leadId(), address(account));
		assertEquals(204, decline(account, asked.requestId(), asked.code()).status());
		assertStop(null, null, declined.leadId());
	}

	private void assertStop(Instant accountOrNull, Instant staffOrNull, String leadId) {
		assertEquals(Optional.ofNullable(accountOrNull), proofs.latestAccountWithdrawal(leadId));
		assertEquals(Optional.ofNullable(staffOrNull), withdrawals.latestRecordedAt(leadId));
	}

	@Test
	void lastStopAt_latestOfTwo() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		String party = paper.record(recordPhone());
		String other = paper.record(recordPhone());
		String lead = house(unique("Last Stop")).leadId();
		assertEquals(Optional.empty(), parties.lastStopAt(LandlordPartyId.of(party)));

		paper.stopAll(party, lead, now.minusSeconds(10));
		paper.stopAll(party, lead, now.minusSeconds(20));
		paper.stopAll(other, lead, now);

		assertEquals(Optional.of(now.minusSeconds(10)), parties.lastStopAt(LandlordPartyId.of(party)));
	}

	/** By lead, whatever the record: a check that was refused or cancelled, and one that kept a contact, count too. */
	@Test
	void leadPhoneMarks_cancelledCheckCounts() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String intake = openIntake("Marks Cancelled");
		String party = paper.record(recordPhone());
		String accepted = paper.accepted(intake, party, Instant.now().minusSeconds(60));
		String lead = leadOf(accepted);
		assertEquals(new LeadPhoneMarks(false, false), parties.leadPhoneMarks(lead));

		jdbc.update("update inventory_owner_proofs set lead_sent_by = 'STAFF' where id = ?", accepted);
		paper.cancel(accepted, Instant.now());

		assertEquals(new LeadPhoneMarks(true, false), parties.leadPhoneMarks(lead));
		assertEquals(new LeadPhoneMarks(false, false), parties.leadPhoneMarks(leadOf(waitingProof(openIntake("Marks Too")).getId())));

		OwnerProof refused = waitingProof(openIntake("Marks Refused"));
		refused.refuseEvidence(PaperRefusalReason.OTHER_PERSON, "STAFF", manager.userId(), "Staff sent it", Instant.now());
		proofs.save(refused);
		assertEquals(new LeadPhoneMarks(true, false), parties.leadPhoneMarks(leadOf(refused.getId())));
	}

	/** An open row may name an old proof too, so the status decides. */
	@Test
	void completedRowNames_openRowDoesNot() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique("Row Names"));
		createdHouse(passed, owner());
		String named = paper.paperResult(passed.leadId(), paper.record(recordPhone()), Instant.now().minusSeconds(60));
		String openRow = openIntake("Row Names Too");
		String waiting = paper.waiting(openRow, paper.record(recordPhone()));
		jdbc.update("update inventory_intakes set proof_id = ? where id = ?", waiting, openRow);

		assertTrue(intakes.completedRowNames(named));
		assertFalse(intakes.completedRowNames(waiting));
	}

	@Test
	void inForceNames_exceptOne() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		assertFalse(proofs.inForceNames(party, null));
		Passed first = house(unique("Paper Names"));
		selected(first.leadId(), first.spaceIds());
		String one = paper.waiting((String) intakeRow(first.leadId()).get("id"), party);

		assertTrue(proofs.inForceNames(party, null));
		assertFalse(proofs.inForceNames(party, one));
		assertFalse(proofs.inForceNames(paper.record(recordPhone()), null));
		Passed second = house(unique("Paper Names Too"));
		selected(second.leadId(), second.spaceIds());
		String two = paper.accepted((String) intakeRow(second.leadId()).get("id"), party, Instant.now());
		assertTrue(proofs.inForceNames(party, one));
		assertEquals(Set.of(party), proofs.recordsInForceOnLead(first.leadId()));

		paper.withdraw(one, Instant.now());
		paper.correct(two, Instant.now());
		assertFalse(proofs.inForceNames(party, null));
		assertEquals(Set.of(), proofs.recordsInForceOnLead(first.leadId()));
	}

	@Test
	void acceptanceCounts_cancelledDoesNot() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		Passed passed = house(unique("Paper Counts"));
		selected(passed.leadId(), passed.spaceIds());
		String intake = (String) intakeRow(passed.leadId()).get("id");
		paper.waiting(intake, party);
		assertFalse(proofs.acceptanceCounts(party));

		String accepted = paper.accepted(intake, party, Instant.now().minusSeconds(3600));
		assertTrue(proofs.acceptanceCounts(party));
		paper.withdraw(accepted, Instant.now());
		assertTrue(proofs.acceptanceCounts(party), "it was accepted all the same");

		paper.cancel(accepted, Instant.now());
		assertFalse(proofs.acceptanceCounts(party));
	}

	/** By the time it was recorded, on any intake of the lead and in any state; an account's proof is none. */
	@Test
	void latestPaperOnLead_byRecordedTime() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique("Paper Latest"));
		proved(passed, owner());
		assertTrue(proofs.latestPaperOnLead(passed.leadId()).isEmpty());
		String intake = (String) intakeRow(passed.leadId()).get("id");
		String party = paper.record(recordPhone());
		String newer = paper.waiting(intake, party);
		String older = paper.waiting(intake, party);
		recordedAt(older, Instant.now().minusSeconds(86_400));

		assertEquals(newer, proofs.latestPaperOnLead(passed.leadId()).orElseThrow().getId());
	}

	private Set<String> valuesOfCheck(String constraint) {
		String definition = jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint where conname = ?",
				String.class, constraint);
		return Pattern.compile("'([A-Z_]+)'").matcher(definition).results().map(match -> match.group(1))
				.collect(Collectors.toCollection(TreeSet::new));
	}

	@Test
	void documentTypesAndReasons_sameAsTheChecks() throws Exception {
		assertEquals(valuesOfCheck("chk_inventory_owner_proofs_document_type"),
				Arrays.stream(PaperDocumentType.values()).map(Enum::name).collect(Collectors.toCollection(TreeSet::new)));
		assertEquals(valuesOfCheck("chk_inventory_owner_proofs_refusal_reason"),
				Arrays.stream(PaperRefusalReason.values()).map(Enum::name).collect(Collectors.toCollection(TreeSet::new)));

		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique("Paper Values"));
		selected(passed.leadId(), passed.spaceIds());
		String waiting = paper.waiting((String) intakeRow(passed.leadId()).get("id"), paper.record(recordPhone()));
		for (PaperDocumentType type : PaperDocumentType.values()) {
			jdbc.update("update inventory_owner_proofs set document_type = ? where id = ?", type.name(), waiting);
			assertEquals(type, proofs.findById(waiting).orElseThrow().evidenceOrNull().documentType());
		}
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("update inventory_owner_proofs set document_type = 'LEASE' where id = ?", waiting));
		Timestamp now = Timestamp.from(Instant.now());
		for (PaperRefusalReason reason : PaperRefusalReason.values()) {
			jdbc.update("update inventory_owner_proofs set owner_check = 'REFUSED', refusal_reason = ?, voided_at = ?, lead_sent_by ="
							+ " 'STAFF', owner_check_by_user_id = ?, owner_check_basis = 'Refused', owner_check_at = ? where id = ?",
					reason.name(), now, manager.userId(), now, waiting);
			assertEquals(reason, proofs.findById(waiting).orElseThrow().evidenceOrNull().refusalReasonOrNull());
		}
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbc.update("update inventory_owner_proofs set refusal_reason = 'CHANGED_MIND' where id = ?", waiting));
	}

	private void recordedAt(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set recorded_at = ? where id = ?", Timestamp.from(at), proofId);
	}

	/** Evidence is placed by the time it was recorded, not by its call: while it waits it has no confirmation time yet. */
	@Test
	void findByLeadIds_ordersByRecordedOrConfirmedThenId() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant now = Instant.now();
		Passed first = house(unique("Paper Order"));
		proved(first, owner());
		String intake = (String) intakeRow(first.leadId()).get("id");
		String account = proofIdOf(first.leadId());
		String party = paper.record(recordPhone());
		String checked = paper.accepted(intake, party, now.minusSeconds(3 * 86_400));
		String waited = paper.waiting(intake, party);
		String waitedToo = paper.waiting(intake, party);
		recordedAt(waited, now.minusSeconds(2 * 86_400));
		recordedAt(waitedToo, now.minusSeconds(2 * 86_400));
		String recordedLater = paper.accepted(intake, party, now.minusSeconds(4 * 86_400));
		recordedAt(recordedLater, now.minusSeconds(86_400));
		Passed second = house(unique("Paper Order Too"));
		proved(second, owner());
		String ofSecond = proofIdOf(second.leadId());
		List<String> expected = Stream.concat(Stream.of(checked), Stream.concat(Stream.of(waited, waitedToo).sorted(),
				Stream.of(recordedLater, account))).toList();

		assertEquals(expected, proofs.findByLeadId(first.leadId()).stream().map(OwnerProof::getId).toList());
		jdbc.update("update inventory_owner_proofs set owner_check = 'DONE' where id in (?, ?)", account, ofSecond);
		List<String> both = Stream.of(first.leadId(), second.leadId()).sorted()
				.flatMap(lead -> lead.equals(first.leadId()) ? Stream.of(checked, recordedLater, account) : Stream.of(ofSecond)).toList();
		assertEquals(both, acceptedOf(first, second));
	}

	private List<String> acceptedOf(Passed... leads) {
		return proofs.findAcceptedByLeadIds(Stream.of(leads).map(Passed::leadId).toList()).stream().map(OwnerProof::getId)
				.toList();
	}

	/** A read of many leads loads what was accepted and nothing else; what ended after its acceptance stays accepted. */
	@Test
	void findAcceptedByLeadIds_waitingRefusedOrCancelled_isNotRead() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed lead = house(unique("Paper Accepted"));
		selected(lead.leadId(), lead.spaceIds());
		String intake = (String) intakeRow(lead.leadId()).get("id");
		String party = paper.record(recordPhone());
		Instant called = Instant.now().minusSeconds(86_400);
		String withdrawn = paper.accepted(intake, party, called);
		paper.withdraw(withdrawn, called.plusSeconds(100));
		String corrected = paper.accepted(intake, party, called.plusSeconds(200));
		paper.correct(corrected, called.plusSeconds(300));
		String cancelled = paper.accepted(intake, party, called.plusSeconds(400));
		paper.cancel(cancelled, called.plusSeconds(500));
		String refused = paper.waiting(intake, party);
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("update inventory_owner_proofs set owner_check = 'REFUSED', refusal_reason = 'OTHER', voided_at = ?,"
				+ " lead_sent_by = 'NOT_ASKED', owner_check_by_user_id = ?, owner_check_basis = 'Refused', owner_check_at = ?"
				+ " where id = ?", now, manager.userId(), now, refused);
		String accepted = paper.accepted(intake, party, called.plusSeconds(600));
		paper.waiting(intake, party);

		assertEquals(List.of(withdrawn, corrected, accepted), acceptedOf(lead));
	}
}
