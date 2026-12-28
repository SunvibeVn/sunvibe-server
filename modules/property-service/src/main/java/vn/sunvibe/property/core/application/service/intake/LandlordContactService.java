package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.LandlordContactChangeCommand;
import vn.sunvibe.property.core.application.command.LandlordContactCheckCommand;
import vn.sunvibe.property.core.application.command.LandlordLeadPhoneCommand;
import vn.sunvibe.property.core.application.command.LandlordPhoneReleaseCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.LandlordContactUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;
import vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.ContactCheckOutcome;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.CheckInput;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Use Case Implementation - a manager changes or releases the contact of a landlord whose evidence was accepted, and somebody who
 * had no part in it checks the contact or lets a lead's own number count again (property-create paper-owner spec 4.6, 6). It asks
 * neither the gate nor the state of the lead, and writes no intake: the landlord's record alone says that the homes wait. The
 * locks are taken in the order lead, number, landlord record, ownership rows. A change and a release are counted in a transaction
 * of their own before them, and a refusal about a number or of a checker leaves its log row in one after it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LandlordContactService implements LandlordContactUseCase {

    private static final String PHONE_FIELD = "phone";
    private static final String NUMBER_TAKEN = "LANDLORD_NUMBER_TAKEN";

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final LandlordAttemptChecks attempts;
    private final LandlordCheckerChecks checkers;
    private final PaperOwnerAssembler paperOwners;
    private final LandlordRecordSteps recordSteps;
    private final LandlordRecordChecks recordChecks;
    private final LandlordContactChecks contactChecks;
    private final LandlordStopChecks stops;
    private final LandlordDeadEndChecks deadEnds;
    private final LandlordReadService reads;
    private final LeadVisibilityPort leads;
    private final StaffContactPort staffContacts;
    private final LandlordLockPort locks;
    private final LandlordPartyDomainRepository parties;
    private final PropertyOwnershipDomainRepository ownerships;
    private final IntakeTrailDomainRepository trail;

    @Override
    public LandlordView change(String leadId, IntakeActor actor, LandlordContactChangeCommand command) {
        String nameOrNull = command.fullNameOrNull() == null ? null : LandlordText.fullName(command.fullNameOrNull());
        String phoneOrNull = command.phoneOrNull() == null ? null : LandlordText.phone(command.phoneOrNull());
        countAttempt(leadId, actor);
        return run("landlord contact change", () -> changeLocked(leadId, actor, command, nameOrNull, phoneOrNull));
    }

    @Override
    public LandlordView release(String leadId, IntakeActor actor, LandlordPhoneReleaseCommand command) {
        String basis = LandlordText.basis(command.basis());
        countAttempt(leadId, actor);
        return run("landlord phone release", () -> releaseLocked(leadId, actor, command, basis));
    }

    @Override
    public LandlordView restoreLeadPhone(String leadId, IntakeActor actor, LandlordLeadPhoneCommand command) {
        String basis = LandlordText.basis(command.basis());
        return run("landlord lead phone restoration", () -> restoreLocked(leadId, actor, command, basis));
    }

    @Override
    public LandlordView check(String leadId, IntakeActor actor, LandlordContactCheckCommand command) {
        String basis = LandlordText.basis(command.basis());
        LandlordContactChecks.requireFieldsOf(command);
        return run("landlord contact check", () -> checkLocked(leadId, actor, command, basis));
    }

    /** Before any lock, so a scalar only; the command asks again whether the caller sees the lead once it holds it. */
    private void countAttempt(String leadId, IntakeActor actor) {
        commands.run("landlord contact attempt", () -> {
            leads.facts(leadId, actor.viewer()).orElseThrow(() -> refused(IntakeError.NOT_FOUND));
            attempts.requireUserWithinLimit(actor.userId(), leadId, IntakeCommandSupport.now());
            return null;
        });
    }

    private LandlordView run(String name, Supplier<LandlordView> command) {
        try {
            return commands.run(name, command);
        } catch (LoggedRefusalException e) {
            log(e);
            throw e.refusal;
        }
    }

    private LandlordView changeLocked(String leadId, IntakeActor actor, LandlordContactChangeCommand command,
                                      String nameOrNull, String phoneOrNull) {
        Opened opened = open(leadId, actor, command.proofId(), phoneOrNull, command.landlordVersion());
        OwnerProof evidence = opened.evidence();
        LandlordParty party = opened.party();
        requireAffected(party, command.affectedProperties());
        if (!party.differs(nameOrNull, phoneOrNull)) {
            throw refused(IntakeError.LANDLORD_UNCHANGED);
        }
        if (phoneOrNull != null) {
            requireFree(phoneOrNull, party, evidence, actor);
        }
        requireWayOut(party, leadId, actor, false, command.deadEndConfirmed());

        Instant now = IntakeCommandSupport.now();
        try {
            recordSteps.changeContact(party, nameOrNull, phoneOrNull, leadId, actor.userId(), now);
        } catch (LandlordPhoneTakenException e) {
            // Somebody wrote the number without its lock: who holds it cannot be read any more in this transaction
            throw numberTaken(evidence, party, actor, List.of(PHONE_FIELD));
        }
        pauseHomes(party, now);
        return reads.answer(opened.lead(), actor, evidence.getId(), now);
    }

    private LandlordView releaseLocked(String leadId, IntakeActor actor, LandlordPhoneReleaseCommand command, String basis) {
        Opened opened = open(leadId, actor, command.proofId(), null, command.landlordVersion());
        LandlordParty party = opened.party();
        requireAffected(party, command.affectedProperties());
        if (party.getPhone() == null) {
            throw refused(IntakeError.LANDLORD_UNCHANGED);
        }
        requireWayOut(party, leadId, actor, true, command.deadEndConfirmed());
        // Before the first write: a lead that could not be asked must not lose its mark in silence (PL-23)
        List<String> losingTheirPhone = recordChecks.leadsLosingTheirPhone(party);

        Instant now = IntakeCommandSupport.now();
        recordSteps.release(party, losingTheirPhone, basis, leadId, actor.userId(), now);
        pauseHomes(party, now);
        return reads.answer(opened.lead(), actor, opened.evidence().getId(), now);
    }

    private LandlordView restoreLocked(String leadId, IntakeActor actor, LandlordLeadPhoneCommand command, String basis) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        OwnerProof evidence = paperOwners.evidence(leadId, command.proofId());
        Predicate<LandlordParty> allowed = party -> checkers.mayRestoreLeadPhone(actor, party, leadId);
        requireAllowed(allowed, parties.findById(recordOf(evidence)).orElseThrow(), evidence, actor);
        LandlordParty party = recordSteps.lock(recordOf(evidence)).orElseThrow();
        requireAllowed(allowed, party, evidence, actor);
        if (!recordChecks.tookPhoneOf(leadId, party)) {
            throw refused(IntakeError.LANDLORD_RECHECK_STATE);
        }
        requireVersion(party, command.landlordVersion());

        Instant now = IntakeCommandSupport.now();
        recordSteps.restoreLeadPhone(party, basis, leadId, actor.userId(), now);
        return reads.answer(lead, actor, evidence.accepted() ? evidence.getId() : null, now);
    }

    private LandlordView checkLocked(String leadId, IntakeActor actor, LandlordContactCheckCommand command, String basis) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        OwnerProof evidence = paperOwners.accepted(leadId, command.proofId());
        Predicate<LandlordParty> allowed = party -> checkers.mayCheckRecord(actor, party, leadId);
        LandlordParty shown = parties.findById(recordOf(evidence)).orElseThrow();
        requireAllowed(allowed, shown, evidence, actor);
        ContactCheckOutcome outcome = command.outcome();
        CheckInput inputOrNull = outcome == ContactCheckOutcome.STAFF_SENT_LEAD ? null
                : LandlordRecordChecks.stated(command.methodOrNull(), command.contactedAtOrNull(), command.numbersUsedOrNull(),
                        command.leadSentByOrNull(), command.nameMatchesPaperOrNull(), command.questionVersionOrNull());
        // The number that waits comes into use, so nobody else may take it meanwhile (spec 6.1)
        String numberOrNull = outcome == ContactCheckOutcome.NEW_CONTACT ? shown.getPendingPhone() : null;
        LandlordParty party = hold(evidence, numberOrNull);
        requireAllowed(allowed, party, evidence, actor);
        if (!party.canBeRechecked(outcome)) {
            throw refused(IntakeError.LANDLORD_RECHECK_STATE);
        }
        requireVersion(party, command.landlordVersion());
        if (outcome == ContactCheckOutcome.NEW_CONTACT && !Objects.equals(numberOrNull, party.getPendingPhone())) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }

        Instant now = IntakeCommandSupport.now();
        if (inputOrNull == null) {
            recordSteps.leadSentByStaff(party, basis, leadId, actor.userId(), now);
        } else {
            LandlordParty after = party.rechecked(outcome == ContactCheckOutcome.NEW_CONTACT, now);
            if (recordChecks.phoneNotAccepted(after)) {
                throw new LoggedRefusalException(refused(IntakeError.LANDLORD_CONTACT_NOT_ACCEPTED, PHONE_FIELD),
                        LandlordAttemptChecks.PHONE_REFUSED, at -> attempts.logRefusedPhone(actor.userId(), leadId, evidence, at));
            }
            ContactCheck check = contactChecks.requireEnough(lead, party, after, inputOrNull, now);
            try {
                recordSteps.recheck(after, outcome, basis, check, leadId, actor.userId(), now);
            } catch (LandlordPhoneTakenException e) {
                throw numberTaken(evidence, party, actor, List.of(PHONE_FIELD));
            }
            ownerships.verifyOwners(stops.standingHomesOf(after), after.getId(), IntakeCommandSupport.today(now));
        }
        return reads.answer(lead, actor, evidence.getId(), now);
    }

    /** Asked before the record is held, and again under its lock: until then its people may change (spec 6.2). */
    private void requireAllowed(Predicate<LandlordParty> allowed, LandlordParty party, OwnerProof evidence, IntakeActor actor) {
        if (!allowed.test(party)) {
            throw new LoggedRefusalException(refused(IntakeError.OWNER_CHECK_NOT_ALLOWED), LandlordAttemptChecks.CHECK_DENIED,
                    now -> attempts.logDenial(actor.userId(), evidence.getBinding().leadId(), evidence, now));
        }
    }

    private static LandlordPartyId recordOf(OwnerProof evidence) {
        return LandlordPartyId.of(evidence.owner().id());
    }

    private static void requireVersion(LandlordParty party, long expected) {
        if (party.getVersion() != expected) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
    }

    /** The lead, its accepted evidence, and the record in the version that the manager read, once it is held. */
    private Opened open(String leadId, IntakeActor actor, String proofId, String numberOrNull, long landlordVersion) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        OwnerProof evidence = paperOwners.accepted(leadId, proofId);
        LandlordParty party = hold(evidence, numberOrNull);
        requireVersion(party, landlordVersion);
        return new Opened(lead, evidence, party);
    }

    /** The lock of the number that this command writes comes before that of the record (spec 6.1). */
    private LandlordParty hold(OwnerProof evidence, String numberOrNull) {
        if (numberOrNull != null && !locks.tryNumber(numberOrNull)) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
        return recordSteps.lock(recordOf(evidence)).orElseThrow();
    }

    private void requireAffected(LandlordParty party, int shown) {
        if (ownerships.countHomesOf(party.getId(), IntakeCommandSupport.today(IntakeCommandSupport.now())) != shown) {
            throw refused(IntakeError.AFFECTED_PROPERTIES_CHANGED);
        }
    }

    /** No staff phone (BR-24), and nobody else's in use or pending. Whether the holder is in use says how to go on (E-31). */
    private void requireFree(String phone, LandlordParty party, OwnerProof evidence, IntakeActor actor) {
        // A phone the port leaves out counts as a staff phone
        if (!Boolean.FALSE.equals(staffContacts.standings(Set.of(phone)).get(phone))) {
            throw new LoggedRefusalException(refused(IntakeError.LANDLORD_CONTACT_NOT_ACCEPTED, PHONE_FIELD),
                    LandlordAttemptChecks.PHONE_REFUSED, now -> trail.recordLandlordAccess(actor.userId(),
                            evidence.getBinding().leadId(), evidence.getIntakeId(), null, LandlordAttemptChecks.PHONE_REFUSED, now));
        }
        Optional<LandlordParty> holder = parties.findByPhone(phone).or(() -> parties.findByPendingPhone(phone))
                .filter(found -> !found.getId().equals(party.getId()));
        if (holder.isPresent()) {
            throw numberTaken(evidence, party, actor,
                    List.of(PHONE_FIELD, recordChecks.used(holder.get()) ? "holder.USED" : "holder.UNUSED"));
        }
    }

    /** The row names the record that was to be changed, never the holder. */
    private LoggedRefusalException numberTaken(OwnerProof evidence, LandlordParty party, IntakeActor actor, List<String> entries) {
        return new LoggedRefusalException(new IntakeRefusedException(IntakeError.LANDLORD_NUMBER_TAKEN, entries), NUMBER_TAKEN,
                now -> trail.recordLandlordAccess(actor.userId(), evidence.getBinding().leadId(), evidence.getIntakeId(),
                        party.getId().getValue(), NUMBER_TAKEN, now));
    }

    /** The last question: without a checker or a number the homes wait until a meeting, so the manager has to know (E-29). */
    private void requireWayOut(LandlordParty party, String leadId, IntakeActor actor, boolean release, boolean confirmed) {
        LandlordDeadEndChecks.DeadEnd left = deadEnds.after(party, leadId, actor.userId(), release);
        List<String> missing = new ArrayList<>();
        if (left.checkersLeft() == 0) {
            missing.add("checkersLeft");
        }
        if (left.leadNumbersLeft() == 0) {
            missing.add("leadNumbersLeft");
        }
        if (!missing.isEmpty() && !confirmed) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_DEAD_END, missing);
        }
    }

    private void pauseHomes(LandlordParty party, Instant now) {
        lockWaits.boundWait();
        ownerships.unverifyHomesOf(party.getId(), IntakeCommandSupport.today(now));
    }

    /** The refusal goes out even when its row cannot be stored: one line then says so, without an id. */
    private void log(LoggedRefusalException refused) {
        try {
            commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                refused.row.accept(IntakeCommandSupport.now());
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("The access log row {} was not stored: {}", refused.action, e.getClass().getSimpleName());
        }
    }

    private static IntakeRefusedException refused(IntakeError error, String... fields) {
        return new IntakeRefusedException(error, List.of(fields));
    }

    private record Opened(IntakeLead lead, OwnerProof evidence, LandlordParty party) {
    }

    /** Carries a refusal that leaves a log row out of its transaction, which it rolls back; it reaches nobody else. */
    private static final class LoggedRefusalException extends RuntimeException {

        private final transient IntakeRefusedException refusal;
        private final String action;
        private final transient Consumer<Instant> row;

        private LoggedRefusalException(IntakeRefusedException refusal, String action, Consumer<Instant> row) {
            super(null, null, false, false);
            this.refusal = refusal;
            this.action = action;
            this.row = row;
        }
    }
}
