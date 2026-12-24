package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/** Evidence on paper through the repository of owner proofs (property-create paper-owner spec 4.3, 8.4). Needs Docker. */
class PaperProofPostgresTest extends IntakeApiTestBase {

	/** What only the proof of an account fills. */
	private static final Set<String> ACCOUNT_COLUMNS = Set.of("request_id", "user_id", "sign_in_losses", "phrase_hash",
			"phrase_expires_at");

	@Autowired
	private OwnerProofDomainRepository proofs;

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
