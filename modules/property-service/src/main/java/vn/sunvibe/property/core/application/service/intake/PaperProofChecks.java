package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;

/**
 * Whether the proof of an intake carries the steps after the check (property-create paper-owner spec 4.4): an account's
 * confirmation as ever, by its own check; evidence on paper by its acceptance and by the landlord record behind it. It runs in
 * its caller's transaction, and an exception of a port reaches the caller.
 */
@Component
@RequiredArgsConstructor
class PaperProofChecks {

    private final IntakeOwners owners;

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

    private static boolean onPaper(IntakeState state) {
        OwnerProof proof = state.proofOrNull();
        return proof != null && proof.isPaper();
    }

    private static boolean accepted(IntakeState state) {
        return state.proofLive() && state.proofOrNull().accepted();
    }
}
