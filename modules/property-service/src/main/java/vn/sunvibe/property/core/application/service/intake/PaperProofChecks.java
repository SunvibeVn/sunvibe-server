package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.LockWaitPort;

/**
 * Whether the proof of an intake carries the steps after the check (property-create paper-owner spec 4.4): an account's
 * confirmation as ever, by its own check; evidence on paper by its acceptance and by the landlord record behind it. It runs in
 * its caller's transaction, and an exception of a port reaches the caller.
 */
@Component
@RequiredArgsConstructor
class PaperProofChecks {

    private final IntakeOwners owners;
    private final IntakeEvaluator evaluator;
    private final LandlordLockPort locks;
    private final LockWaitPort lockWaits;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final LandlordStopChecks stops;

    /** Search, target, availability, preview and restoration. For an account nothing else is read. */
    boolean carries(IntakeState state) {
        if (!onPaper(state)) {
            return state.checkDone();
        }
        return accepted(state) && owners.standing(state.proofOrNull().owner()).usable();
    }

    /** A completion: a staff phone does not count here, because the completion refuses it by itself, after the versions. */
    boolean carriesCompletion(IntakeState state) {
        if (!onPaper(state)) {
            return state.checkDone();
        }
        return accepted(state) && owners.standingBesideThePhone(state.proofOrNull().owner()).usable();
    }

    /**
     * The same, decided for good (spec 4.7, 6.1): the landlord record FOR SHARE until the transaction ends, then the evidence
     * and the record read again, and a call that is later than the stop time of the lead and, for a home, of the home. An account
     * that withdraws holds the lead, as the caller does, so its word is before this or after it. Only for evidence on paper that
     * {@link #carriesCompletion} let through; the staff phone is left to the caller here too.
     *
     * @param homeOrNull the home that is linked or restored; null for one that is created
     * @return the record as it stays until the transaction ends
     */
    LandlordParty requireUnderLock(IntakeState state, String homeOrNull) {
        OwnerProof read = state.proofOrNull();
        lockWaits.boundWait();
        LandlordParty party = locks.withinRecordWait(() -> parties.lockForShare(LandlordPartyId.of(read.owner().id())))
                .orElseThrow(PaperProofChecks::refused);
        OwnerProof proof = proofs.findById(read.getId()).orElseThrow(PaperProofChecks::refused);
        boolean carries = proof.accepted() && evaluator.proofLive(proof, state.currentOrNull())
                && owners.standingBesideThePhone(proof.owner()).usable() && laterThanTheStop(proof, homeOrNull);
        if (!carries) {
            throw refused();
        }
        return party;
    }

    /** For accepted evidence the time of confirmation is that of the call or the meeting. */
    private boolean laterThanTheStop(OwnerProof proof, String homeOrNull) {
        return stops.calledAfterTheLeadStopped(proof)
                && (homeOrNull == null || stops.stopTimeOf(homeOrNull).map(proof.getConfirmedAt()::isAfter).orElse(true));
    }

    private static IntakeRefusedException refused() {
        return new IntakeRefusedException(IntakeError.OWNER_PROOF_REQUIRED);
    }

    static boolean onPaper(IntakeState state) {
        OwnerProof proof = state.proofOrNull();
        return proof != null && proof.isPaper();
    }

    private static boolean accepted(IntakeState state) {
        return state.proofLive() && state.proofOrNull().accepted();
    }
}
