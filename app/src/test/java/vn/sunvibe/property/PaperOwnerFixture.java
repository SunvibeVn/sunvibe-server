package vn.sunvibe.property;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.jdbc.core.JdbcTemplate;

import vn.sunvibe.property.core.domain.model.intake.ScopeHash;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.PairKey;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * Homes of landlord records and their evidence on paper, written by SQL as the commands of a later slice will write them
 * (property-create paper-owner spec 4.3, 4.4); the CHECKs of the schema keep the rows honest. Times come from the caller or
 * from this JVM, never from the database.
 */
final class PaperOwnerFixture {

	/** The version of the questions a checker asks. */
	private static final String QUESTIONS = "paper-check-2026-12";
	private static final String OPEN = "('DRAFT', 'AWAITING_OWNER', 'OWNER_CONFIRMED', 'CASE_OPEN')";
	/** Apart from the ids that a test writes by itself. */
	private static final AtomicLong ROW_IDS = new AtomicLong(1_000_000);

	private final JdbcTemplate jdbc;
	private final IdGenerator<String> ids;
	private final String recorderId;
	private final String checkerId;
	private final Set<String> records;

	/** @param records receives every record made here, for the clean-up of the class */
	PaperOwnerFixture(JdbcTemplate jdbc, IdGenerator<String> ids, String recorderId, String checkerId, Set<String> records) {
		this.jdbc = jdbc;
		this.ids = ids;
		this.recorderId = recorderId;
		this.checkerId = checkerId;
		this.records = records;
	}

	/** A record in use: ACTIVE, its contact checked, no stop yet. */
	String record(String phone) {
		String id = ids.generateId();
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("insert into landlord_parties (id, full_name, phone, state, checked_at, created_by_user_id, name_by_user_id,"
						+ " phone_by_user_id, created_at, updated_at) values (?, 'Record Holder', ?, 'ACTIVE', ?, ?, ?, ?, ?, ?)", id,
				phone, now, recorderId, recorderId, recorderId, now, now);
		records.add(id);
		return id;
	}

	/**
	 * The account result of this lead becomes the record's: the home names no user, its OWNER row names the record, and the
	 * result names accepted evidence in place of the account's proof. Answers the id of that evidence.
	 */
	String paperResult(String leadId, String partyId, Instant calledAt) {
		return paperResultOn(jdbc.queryForObject("select id from inventory_intakes where lead_id = ? and status = 'COMPLETED'"
				+ " order by intake_no desc limit 1", String.class, leadId), partyId, calledAt);
	}

	/** The same for this completed row, of a lead that may have several. */
	String paperResultOn(String intakeId, String partyId, Instant calledAt) {
		String propertyId = jdbc.queryForObject("select result_property_id from inventory_intakes where id = ?", String.class, intakeId);
		jdbc.update("update properties set owner_id = null where id = ?", propertyId);
		jdbc.update("update property_ownerships set user_id = null, party_id = ?, verification_state = 'VERIFIED'"
				+ " where property_id = ? and relation_type = 'OWNER'", partyId, propertyId);
		String proofId = accepted(intakeId, partyId, calledAt);
		jdbc.update("update inventory_intakes set proof_id = ? where id = ?", proofId, intakeId);
		return proofId;
	}

	/**
	 * Evidence of this record on the row, accepted after a call at this time. The proof in force is voided first; an open row
	 * becomes OWNER_CONFIRMED, a completed one keeps the proof it names, as before a restoration.
	 */
	String accepted(String intakeId, String partyId, Instant calledAt) {
		String proofId = evidence(intakeId, partyId, calledAt.minusSeconds(3600), null, null);
		jdbc.update("update inventory_owner_proofs set owner_check = 'DONE', confirmed_at = ?, statement_version = ?,"
						+ " check_method = 'CALL', numbers_used = 'LEAD_PHONE,LANDLORD_PHONE', lead_sent_by = 'LANDLORD',"
						+ " owner_check_by_user_id = ?, owner_check_basis = 'Called both numbers', owner_check_at = ?,"
						+ " typed_cleared_at = null where id = ?", Timestamp.from(calledAt), QUESTIONS, checkerId,
				Timestamp.from(calledAt.plusSeconds(60)), proofId);
		moveOpenRow(intakeId, "OWNER_CONFIRMED");
		return proofId;
	}

	/** The same, not checked yet; an open row becomes AWAITING_OWNER. */
	String waiting(String intakeId, String partyId) {
		String proofId = evidence(intakeId, partyId, Instant.now(), "Record Holder", "+84990000000");
		moveOpenRow(intakeId, "AWAITING_OWNER");
		return proofId;
	}

	/** The evidence waits no more: a checker refused it, as the command leaves it. */
	void refuse(Object proofId, String reason, String leadSentBy, String byUserId) {
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("update inventory_owner_proofs set owner_check = 'REFUSED', refusal_reason = ?, voided_at = ?, lead_sent_by = ?,"
						+ " owner_check_by_user_id = ?, owner_check_basis = 'The checker noted this', owner_check_at = ? where id = ?",
				reason, now, leadSentBy, byUserId, now, proofId);
	}

	void withdraw(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set withdrawn_at = ? where id = ?", Timestamp.from(at), proofId);
	}

	/** The acceptance is cancelled: it never counts again. */
	void cancel(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set cancelled_at = ?, cancelled_by_user_id = ?, cancel_basis = 'Wrong person',"
						+ " voided_at = coalesce(voided_at, ?) where id = ?", Timestamp.from(at), checkerId, Timestamp.from(at),
				proofId);
	}

	/** The evidence is corrected: this one is over, as the command leaves it. */
	void correct(String proofId, Instant at) {
		jdbc.update("update inventory_owner_proofs set corrected_at = ?, voided_at = coalesce(voided_at, ?) where id = ?",
				Timestamp.from(at), Timestamp.from(at), proofId);
	}

	/** A manager ruled just now that the intake, in the scope of its evidence in force, is this home. Answers the id of the case. */
	String caseDecided(String intakeId, String propertyId) {
		String id = ids.generateId();
		Timestamp now = Timestamp.from(Instant.now());
		int written = jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash,"
						+ " signal, status, outcome, decided_at, created_at) select ?, intake_id, ?, ?, scope_hash, 'ADDRESS', 'DECIDED',"
						+ " 'SAME_ASSET', ?, ? from inventory_owner_proofs where intake_id = ? and withdrawn_at is null and voided_at is null",
				id, propertyId, "P:" + propertyId + ":" + intakeId, now, now, intakeId);
		if (written != 1) {
			throw new IllegalStateException("The intake has no evidence in force.");
		}
		return id;
	}

	/** An open case asks whether the intake, in the scope it has now, is this home. Answers the id of the case. */
	String caseOpen(String intakeId, String propertyId, String signal) {
		String id = ids.generateId();
		String scope = scopeOf(intakeId);
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash, signal, status,"
						+ " created_at) values (?, ?, ?, ?, ?, ?, 'OPEN', ?)", id, intakeId, propertyId, "LINK_PLACE".equals(signal)
						? PairKey.linkPlace(propertyId, intakeId, scope) : PairKey.property(propertyId, intakeId, scope), scope, signal,
				Timestamp.from(Instant.now()));
		return id;
	}

	/** An open case asks whether the two intakes, each in the scope it has now, are one home. Answers the id of the case. */
	String pairOpen(String intakeId, String otherId) {
		String id = ids.generateId();
		String scope = scopeOf(intakeId);
		String otherScope = scopeOf(otherId);
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_intake_id, pair_key, scope_hash,"
						+ " candidate_scope_hash, signal, status, created_at) values (?, ?, ?, ?, ?, ?, 'INTAKE', 'OPEN', ?)", id, intakeId,
				otherId, PairKey.intakes(intakeId, scope, otherId, otherScope), scope, otherScope, Timestamp.from(Instant.now()));
		return id;
	}

	/** A manager ruled just now that the two intakes, each in the scope it has now, are one home, and that the winner goes on. */
	String pairDecided(String waitingId, String winnerId) {
		String id = ids.generateId();
		Timestamp now = Timestamp.from(Instant.now());
		String scope = scopeOf(waitingId);
		String winnerScope = scopeOf(winnerId);
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_intake_id, pair_key, scope_hash,"
						+ " candidate_scope_hash, signal, status, outcome, proceeding_intake_id, decided_at, created_at)"
						+ " values (?, ?, ?, ?, ?, ?, 'INTAKE', 'DECIDED', 'SAME_ASSET', ?, ?, ?)", id, waitingId, winnerId,
				PairKey.intakes(waitingId, scope, winnerId, winnerScope), scope, winnerScope, winnerId, now, now);
		return id;
	}

	/** A manager ruled just now on this open case that both sides are one home; the winner, of two intakes, goes on. */
	void ruledSame(String caseId, String winnerIdOrNull) {
		jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'SAME_ASSET', proceeding_intake_id = ?,"
				+ " basis = 'Checked both files', decided_by_user_id = ?, decided_at = ?, version = version + 1 where id = ?",
				winnerIdOrNull, checkerId, Timestamp.from(Instant.now()), caseId);
	}

	/** What a manager said just now about the owner of this evidence and that of the other side, as the command stores it. */
	void answered(String caseId, String proofId, OwnerRef other, String answer) {
		String otherParty = other.isParty() ? other.id() : null;
		jdbc.update("insert into inventory_case_owner_answers (id, case_id, waiting_proof_id, waiting_user_id, waiting_party_id,"
						+ " other_user_id, other_party_id, answer, target_party_id, basis, answered_by_user_id, answered_at) select ?, ?, id,"
						+ " user_id, party_id, ?, ?, ?, case when party_id is null then null else ? end, 'Compared both files', ?, ?"
						+ " from inventory_owner_proofs where id = ?", ROW_IDS.incrementAndGet(), caseId, other.isParty() ? null : other.id(),
				otherParty, answer, "SAME_PERSON".equals(answer) ? otherParty : null, checkerId, Timestamp.from(Instant.now()), proofId);
	}

	/** What the landlord answered at this time about the confirmations that accounts gave on the lead before. */
	void oldConfirmations(String proofId, String answer, Instant at) {
		boolean asked = !"IN_DOUBT".equals(answer);
		Timestamp time = Timestamp.from(at);
		jdbc.update("insert into inventory_old_confirmation_answers (id, lead_id, proof_id, answer, confirmed_by, contacted_at,"
						+ " check_method, numbers_used, lead_sent_by, question_version, basis, recorded_by_user_id, recorded_at)"
						+ " select ?, lead_id, id, ?, 'LANDLORD', ?, ?, ?, ?, 'old-confirmations-2026-12', 'Asked who had confirmed', ?, ?"
						+ " from inventory_owner_proofs where id = ?", ROW_IDS.incrementAndGet(), answer, asked ? time : null,
				asked ? "CALL" : null, asked ? "LEAD_PHONE" : null, asked ? "LANDLORD" : "NOT_ASKED", checkerId, time, proofId);
	}

	/** An account without a say any more tried to withdraw at this time. */
	void triedInVain(String intakeId, Instant at) {
		jdbc.update("insert into inventory_intake_events (intake_id, action, occurred_at) values (?, 'OWNER_WITHDRAWAL_NOT_COUNTED', ?)",
				intakeId, Timestamp.from(at));
	}

	/** The landlord stops everything. */
	void stopAll(String partyId) {
		jdbc.update("update landlord_parties set state = 'STOPPED', stops = stops + 1 where id = ?", partyId);
	}

	/** The same as a manager records it from this lead, at this time. */
	void stopAll(String partyId, String leadId, Instant at) {
		stopAll(partyId);
		jdbc.update("insert into landlord_party_history (id, party_id, type, actor_user_id, lead_id, told_on, channel, informant,"
						+ " occurred_at) values (?, ?, 'STOPPED', ?, ?, ?, 'PHONE_CALL', 'LANDLORD', ?)", ROW_IDS.incrementAndGet(),
				partyId, checkerId, leadId, Date.valueOf(LocalDate.of(2026, 12, 20)), Timestamp.from(at));
	}

	/** Staff recorded at this time that the landlord withdraws the home of this intake; the proofs stay as they are. */
	void withdrawalRecorded(String intakeId, Instant at) {
		jdbc.update("insert into inventory_owner_withdrawals (id, intake_id, lead_id, told_on, channel, informant,"
						+ " recorded_by_user_id, recorded_at) select ?, id, lead_id, ?, 'PHONE_CALL', 'LANDLORD', ?, ? from inventory_intakes"
						+ " where id = ?", ROW_IDS.incrementAndGet(), Date.valueOf(LocalDate.of(2026, 12, 20)), checkerId,
				Timestamp.from(at), intakeId);
	}

	/** The record is in use again; what was accepted before the stop stays dead by its count. */
	void active(String partyId) {
		jdbc.update("update landlord_parties set state = 'ACTIVE' where id = ?", partyId);
	}

	void recheck(String partyId, Instant sinceOrNull) {
		jdbc.update("update landlord_parties set recheck_since = ? where id = ?",
				sinceOrNull == null ? null : Timestamp.from(sinceOrNull), partyId);
	}

	/** This user released the phone of the record, and the lead had left that very phone. */
	void leadPhoneDropped(String partyId, String leadId, String byUserId) {
		jdbc.update("insert into landlord_party_history (id, party_id, type, actor_user_id, lead_id, occurred_at) values (?, ?,"
						+ " 'LEAD_PHONE_DROPPED', ?, ?, ?)", ROW_IDS.incrementAndGet(), partyId, byUserId, leadId,
				Timestamp.from(Instant.now()));
	}

	/** A released phone is a recheck, then a phone of null; a phone that comes back was typed by the recorder. */
	void phone(String partyId, String phoneOrNull) {
		jdbc.update("update landlord_parties set phone = ?, phone_by_user_id = coalesce(phone_by_user_id, ?) where id = ?",
				phoneOrNull, recorderId, partyId);
	}

	private String evidence(String intakeId, String partyId, Instant recordedAt, String nameOrNull, String phoneOrNull) {
		jdbc.update("update inventory_owner_proofs set voided_at = ?, phrase_hash = null where intake_id = ? and withdrawn_at is null"
				+ " and voided_at is null", Timestamp.from(Instant.now()), intakeId);
		Map<String, Object> row = jdbc.queryForMap("select lead_id, intent_cycle, source_checklist_id from inventory_intakes"
				+ " where id = ?", intakeId);
		String id = ids.generateId();
		jdbc.update("insert into inventory_owner_proofs (id, intake_id, lead_id, intent_cycle, checklist_id, scope_hash,"
						+ " owner_check, phrase_failed_attempts, party_id, party_stops, document_type, document_date, file_reference,"
						+ " name_on_document, typed_phone, recorded_by_user_id, recorded_at, typed_cleared_at) values (?, ?, ?, ?, ?, ?,"
						+ " 'REQUIRED', 0, ?, (select stops from landlord_parties where id = ?), 'TITLE_CERTIFICATE', ?, ?, ?, ?, ?, ?,"
						+ " ?)", id, intakeId, row.get("lead_id"), row.get("intent_cycle"), row.get("source_checklist_id"),
				scopeOf(intakeId), partyId, partyId, Date.valueOf(LocalDate.of(2020, 5, 4)),
				String.format("HS-2026-%05d", IntakeApiTestBase.SEQUENCE.incrementAndGet() % 100000), nameOrNull, phoneOrNull,
				recorderId, Timestamp.from(recordedAt), nameOrNull == null ? Timestamp.from(recordedAt) : null);
		return id;
	}

	private String scopeOf(String intakeId) {
		return ScopeHash.of(jdbc.queryForList("select space ->> 'spaceId' from inventory_intakes i,"
				+ " jsonb_array_elements(i.selection::jsonb) space where i.id = ?", String.class, intakeId));
	}

	private void moveOpenRow(String intakeId, String status) {
		jdbc.update("update inventory_intakes set status = ?, version = version + 1 where id = ? and status in " + OPEN, status,
				intakeId);
	}
}
