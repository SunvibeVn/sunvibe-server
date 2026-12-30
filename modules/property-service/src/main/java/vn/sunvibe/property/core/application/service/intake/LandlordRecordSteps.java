package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.exception.LandlordRecordMovedException;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.ContactCheckOutcome;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Which landlord record evidence belongs to, what a check changes on it, and when a record that nobody uses ends
 * (property-create paper-owner spec 4.2, 4.4, 4.5). It runs in its caller's transaction, under the locks of the lead and the
 * intake, and of the number for a command that writes one. Records are locked in id
 * order, and whatever a choice rests on is read again under those locks.
 */
@Component
@RequiredArgsConstructor
public class LandlordRecordSteps {

    private final LandlordRecordChecks checks;
    private final LandlordPartyDomainRepository parties;
    private final OwnerProofDomainRepository proofs;
    private final CaseOwnerAnswerDomainRepository answers;
    private final LandlordLockPort locks;
    private final LockWaitPort lockWaits;
    private final IdGenerator<String> ulidGenerator;
    private final IdGenerator<Long> snowflakeGenerator;

    /**
     * The record that has this phone, in use or pending; else the record of the evidence in force on this intake, corrected in
     * place while nobody else uses it and no case answer names it, so a typing error leaves no second person behind; else a new one.
     *
     * @param onlyThisOrNull the record of the lead's result: any other one, or a new one, is LANDLORD_NOT_OF_RESULT, and then
     *                       nothing was written
     * @param alsoLock       records that {@link #discardUnused} will visit at the end, so that all are locked in one go
     * @throws LandlordRecordMovedException the choice does not hold under the locks; the caller's transaction has to end
     */
    LandlordParty findOrCreate(String intakeId, String leadId, String fullName, String phone, String userId,
                               LandlordPartyId onlyThisOrNull, Set<String> alsoLock, Instant now) {
        Optional<LandlordParty> holder = parties.findByPhone(phone).or(() -> parties.findByPendingPhone(phone));
        if (onlyThisOrNull != null && holder.map(LandlordParty::getId).filter(onlyThisOrNull::equals).isEmpty()) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_NOT_OF_RESULT);
        }
        if (holder.isPresent()) {
            LandlordParty found = lock(alsoLock, holder.get().getId()).get(holder.get().getId().getValue());
            if (found == null || found.getDiscardedAt() != null
                    || !phone.equals(found.getPhone()) && !phone.equals(found.getPendingPhone())) {
                throw new LandlordRecordMovedException();
            }
            return found;
        }
        Optional<OwnerProof> own = proofs.findInForce(intakeId).filter(OwnerProof::isPaper);
        if (own.isPresent()) {
            LandlordPartyId id = LandlordPartyId.of(own.get().owner().id());
            if (parties.findById(id).filter(party -> ofThisEvidenceOnly(party, own.get())).isPresent()) {
                LandlordParty mine = lock(alsoLock, id).get(id.getValue());
                if (!ofThisEvidenceOnly(mine, own.get())) {
                    throw new LandlordRecordMovedException();
                }
                return correct(mine, fullName, phone, userId, leadId, now);
            }
        }
        lock(alsoLock, null);
        return create(fullName, phone, userId, leadId, now);
    }

    /**
     * The record that a manager's answer named, under its lock: the evidence belongs to it, and nothing on it changes.
     *
     * @param alsoLock as for {@link #findOrCreate}
     * @throws LandlordRecordMovedException the record ended meanwhile
     */
    LandlordParty bound(LandlordPartyId id, Set<String> alsoLock) {
        LandlordParty party = lock(alsoLock, id).get(id.getValue());
        if (party == null || party.getDiscardedAt() != null) {
            throw new LandlordRecordMovedException();
        }
        return party;
    }

    /**
     * Frees the phone of every record of these that is not in use and that no evidence in force names (BR-23). The last step
     * of a command, after its last proof is written.
     *
     * @param leadIdOrNull      null with the user when nobody did it, but the daily clean-up
     * @param actorUserIdOrNull as the lead
     * @return how many it was
     */
    int discardUnused(Collection<String> touchedPartyIds, String leadIdOrNull, String actorUserIdOrNull, Instant now) {
        int discarded = 0;
        for (LandlordParty party : lock(touchedPartyIds, null).values()) {
            if (discardIfUnused(party, leadIdOrNull, actorUserIdOrNull, now)) {
                discarded++;
            }
        }
        return discarded;
    }

    /** {@link #discardUnused} for one record under its lock; whether evidence names it is asked after that lock. */
    boolean discardIfUnused(LandlordParty party, String leadIdOrNull, String actorUserIdOrNull, Instant now) {
        if (party.getDiscardedAt() != null || checks.used(party) || proofs.inForceNames(party.getId().getValue(), null)) {
            return false;
        }
        parties.update(party.discarded(now));
        record(party.getId(), LandlordPartyHistoryType.DISCARDED, leadIdOrNull, actorUserIdOrNull, now);
        return true;
    }

    /** The name and the phone of this locked record, which was discarded long enough ago, are erased (BR-23). */
    void forget(LandlordParty party, Instant now) {
        parties.update(party.forgotten(now));
        record(party.getId(), LandlordPartyHistoryType.FORGOTTEN, null, null, now);
    }

    /** Holds these records until the end of the transaction, in the order of their ids. */
    void lockAll(Collection<String> partyIds) {
        lock(partyIds, null);
    }

    /** The record under its lock, as it is then. */
    Optional<LandlordParty> lock(LandlordPartyId id) {
        return lock(Set.of(), id).values().stream().findFirst();
    }

    /**
     * Evidence of this locked record is being accepted (spec 4.4). It comes before the evidence itself changes: whether the
     * record was in use is asked without this acceptance, and the typed name goes with it.
     */
    void accept(LandlordParty party, OwnerProof waiting, String basis, ContactCheck check, String userId, Instant now) {
        PaperEvidence evidence = waiting.evidenceOrNull();
        store(party, party.verified(evidence.nameOnDocumentOrNull(), evidence.recordedByUserId(), checks.used(party), now));
        recordCheck(party.getId(), LandlordPartyHistoryType.ACCEPTED, waiting, basis, check, userId, now);
    }

    /** This evidence of the locked record takes the place of an accepted one that was typed wrong; the record stays as it is. */
    void evidenceCorrected(LandlordParty party, OwnerProof evidence, String userId, Instant now) {
        recordCheck(party.getId(), LandlordPartyHistoryType.EVIDENCE_CORRECTED, evidence, null, null, userId, now);
    }

    /**
     * A manager types another contact of this locked record (spec 4.6), under the lock of the phone when one is typed.
     *
     * @throws vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException another record holds the phone all the same;
     *                                                                               the caller's transaction has to end
     */
    void changeContact(LandlordParty party, String nameOrNull, String phoneOrNull, String leadId, String userId, Instant now) {
        lockWaits.boundWait();
        parties.update(party.contactChanged(nameOrNull, phoneOrNull, userId, now));
        record(party.getId(), LandlordPartyHistoryType.CONTACT_CHANGED, leadId, userId, now);
    }

    /**
     * This locked record gives up its phone (spec 4.6). Each lead whose own phone counts no more gets an entry with its id, before
     * that of the release.
     *
     * @param leadIdsLosingTheirPhone asked before the first write, so a failing answer leaves nothing behind
     */
    void release(LandlordParty party, List<String> leadIdsLosingTheirPhone, String basis, String leadId, String userId, Instant now) {
        for (String losing : leadIdsLosingTheirPhone) {
            record(party.getId(), LandlordPartyHistoryType.LEAD_PHONE_DROPPED, losing, userId, now);
        }
        parties.update(party.released(now));
        recordDecision(party.getId(), LandlordPartyHistoryType.PHONE_RELEASED, leadId, basis, userId, now);
    }

    /**
     * Somebody independent checked the contact (spec 4.6).
     *
     * @param after the locked record as the check leaves it
     */
    void recheck(LandlordParty after, ContactCheckOutcome outcome, String basis, ContactCheck check, String leadId, String userId,
                 Instant now) {
        lockWaits.boundWait();
        parties.update(after);
        LandlordPartyHistoryType type = outcome == ContactCheckOutcome.NEW_CONTACT ? LandlordPartyHistoryType.CONTACT_ACCEPTED
                : LandlordPartyHistoryType.CONTACT_KEPT;
        parties.recordHistory(new LandlordPartyHistoryEntry(snowflakeGenerator.generateId(), after.getId(), type, userId, leadId,
                null, basis, check, null, now));
    }

    /**
     * The landlord said that staff sent this lead: kept once, and not again when an earlier check of the lead or an answer
     * about old confirmations heard it (property-create PL-16).
     */
    void leadSentByStaff(LandlordParty party, String basis, String leadId, String userId, Instant now) {
        if (!parties.leadPhoneMarks(leadId).staffSentLead()) {
            recordDecision(party.getId(), LandlordPartyHistoryType.LEAD_SENT_BY_STAFF, leadId, basis, userId, now);
        }
    }

    /** The own phone of this lead counts again (spec 4.6). The locked record stays as it is, and so does its recheck. */
    void restoreLeadPhone(LandlordParty party, String basis, String leadId, String userId, Instant now) {
        recordDecision(party.getId(), LandlordPartyHistoryType.LEAD_PHONE_RESTORED, leadId, basis, userId, now);
    }

    private void recordDecision(LandlordPartyId id, LandlordPartyHistoryType type, String leadId, String basis, String userId,
                                Instant now) {
        parties.recordHistory(new LandlordPartyHistoryEntry(snowflakeGenerator.generateId(), id, type, userId, leadId, null, basis,
                null, null, now));
    }

    /** The landlord of this locked record stops every home. Each entry counts one step of the counter. */
    void stop(LandlordParty party, WithdrawalReport report, String leadId, String userId, Instant now) {
        parties.update(party.stopped(now));
        parties.recordHistory(new LandlordPartyHistoryEntry(snowflakeGenerator.generateId(), party.getId(),
                LandlordPartyHistoryType.STOPPED, userId, leadId, null, null, null, report, now));
    }

    /**
     * An acceptance of this locked record was cancelled and is stored as such: who else verified the record counts now, and a
     * stop that only this acceptance had ended goes on. A contact that is verified by a check of its own stays so. One that was
     * changed again after that waits for a check only as long as an acceptance is left from which somebody could check it.
     */
    void afterCancellation(LandlordParty party, OwnerProof cancelled, String basis, String userId, Instant now) {
        Set<String> notByThem = Stream.of(party.getCreatedByUserId(), party.getNameByUserId(), party.getPhoneByUserId())
                .filter(Objects::nonNull).collect(Collectors.toSet());
        String id = party.getId().getValue();
        boolean stillUsed = proofs.acceptanceCounts(id);
        // An older check than the one the record goes by says nothing: the record was out of use in between
        boolean checkedByItself = party.getCheckedAt() != null && (stillUsed || party.getRecheckSince() == null)
                && parties.lastRecheckAt(party.getId()).filter(party.getCheckedAt()::equals).isPresent();
        LandlordParty after = checkedByItself ? party
                : party.verificationReadAgain(proofs.firstCheckNotBy(id, notByThem).orElse(null), stillUsed, now);
        boolean stopGoesOn = after.getState() == LandlordPartyState.ACTIVE && after.getStops() > 0 && proofs.findByPartyId(id).stream()
                .noneMatch(proof -> proof.accepted() && proof.sameCounter(after.getStops()));
        store(party, stopGoesOn ? after.stoppedAgain(now) : after);
        recordCheck(party.getId(), LandlordPartyHistoryType.ACCEPTANCE_CANCELLED, cancelled, basis, null, userId, now);
    }

    /**
     * A record on which nothing changes keeps its version, so one call may serve two homes; a cancellation after which nobody
     * uses it is the exception ({@link LandlordParty#verificationReadAgain}).
     */
    private void store(LandlordParty before, LandlordParty after) {
        if (after != before) {
            parties.update(after);
        }
    }

    private void recordCheck(LandlordPartyId id, LandlordPartyHistoryType type, OwnerProof evidence, String basisOrNull,
                             ContactCheck checkOrNull, String userId, Instant now) {
        parties.recordHistory(new LandlordPartyHistoryEntry(snowflakeGenerator.generateId(), id, type, userId,
                evidence.getBinding().leadId(), evidence.getId(), basisOrNull, checkOrNull, null, now));
    }

    private LandlordParty correct(LandlordParty mine, String fullName, String phone, String userId, String leadId, Instant now) {
        LandlordParty corrected = mine.corrected(fullName, phone, userId, now);
        parties.update(corrected);
        record(corrected.getId(), LandlordPartyHistoryType.NAME_OR_PHONE_CORRECTED, leadId, userId, now);
        return corrected;
    }

    /** An insert that finds the phone taken ends the attempt; the next one finds its holder and locks it in order. */
    private LandlordParty create(String fullName, String phone, String userId, String leadId, Instant now) {
        LandlordParty created = LandlordParty.create(LandlordPartyId.of(ulidGenerator.generateId()), fullName, phone, userId, now);
        lockWaits.boundWait();
        if (!parties.insertIfAbsent(created)) {
            throw new LandlordRecordMovedException();
        }
        record(created.getId(), LandlordPartyHistoryType.CREATED, leadId, userId, now);
        return created;
    }

    private void record(LandlordPartyId id, LandlordPartyHistoryType type, String leadIdOrNull, String actorUserIdOrNull,
                        Instant now) {
        parties.recordHistory(new LandlordPartyHistoryEntry(snowflakeGenerator.generateId(), id, type, actorUserIdOrNull,
                leadIdOrNull, null, null, null, null, now));
    }

    private boolean ofThisEvidenceOnly(LandlordParty party, OwnerProof evidence) {
        return party != null && party.getDiscardedAt() == null && !checks.used(party)
                && !proofs.inForceNames(party.getId().getValue(), evidence.getId())
                && !answers.namesRecord(party.getId().getValue());
    }

    /** Each of these records as it is once its lock is held, in the order of the ids; an unknown id is left out. */
    private Map<String, LandlordParty> lock(Collection<String> partyIds, LandlordPartyId oneMoreOrNull) {
        Set<String> ordered = new TreeSet<>(partyIds);
        if (oneMoreOrNull != null) {
            ordered.add(oneMoreOrNull.getValue());
        }
        Map<String, LandlordParty> locked = new LinkedHashMap<>();
        for (String id : ordered) {
            lockWaits.boundWait();
            locks.withinRecordWait(() -> parties.lockById(LandlordPartyId.of(id))).ifPresent(party -> locked.put(id, party));
        }
        return locked;
    }
}
