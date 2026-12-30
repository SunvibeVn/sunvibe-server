package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.Optional;

/**
 * What every command of a checker about evidence on paper begins with (property-create paper-owner spec 5.2, 6): the lead and the
 * evidence that is named, whether this caller may, and the locks in the order lead, intakes, evidence, undecided cases, landlord
 * record. It runs in the transaction of the service that calls it.
 */
@Component
@RequiredArgsConstructor
class PaperCheckSteps {

    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final LandlordCheckerChecks checkers;
    private final LandlordRecordSteps recordSteps;
    private final OwnerProofDomainRepository proofs;

    record Opened(IntakeState state, OwnerProof proof, Instant now) {
    }

    record Held(OwnerProof proof, LandlordParty party) {
    }

    /**
     * @param refusalOrNull  a refusal that leaves an access log row; its transaction wrote nothing
     * @param evidenceOrNull what that row names; null when the lead never had evidence on paper, and then there is none
     */
    record Outcome(IntakeBlockView blockOrNull, IntakeRefusedException refusalOrNull, OwnerProof evidenceOrNull) {

        static Outcome done(IntakeBlockView block) {
            return new Outcome(block, null, null);
        }
    }

    /**
     * What the commands open with: a lead the caller sees, and evidence on it. The time of the command is taken once the lead is
     * held, so evidence ends no earlier than the work that went before.
     */
    Opened open(String leadId, IntakeActor actor, String proofId) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        Instant now = IntakeCommandSupport.now();
        IntakeState state = support.lockedState(lead, now);
        OwnerProof proof = proofs.findOnLead(leadId, proofId)
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        return new Opened(state, proof, now);
    }

    /**
     * What a caller is answered who had a part in the lead, the evidence or its contact, or in a side of a ruled pair in which the
     * lead waits (PL-47); empty for everybody else. Asked before anything about the evidence is answered, and again once the
     * record is held: until then a command on another lead may end what verified a contact (spec 6.2).
     */
    Optional<Outcome> keptOut(IntakeActor actor, Opened opened) {
        if (!checkers.mayCheck(actor, opened.state().lead(), opened.proof())) {
            return Optional.of(denied(opened, IntakeError.OWNER_CHECK_NOT_ALLOWED));
        }
        if (!opened.proof().isPaper()) {
            throw new IntakeRefusedException(IntakeError.OWNER_PATH_CLOSED);
        }
        return checkers.independentOfFirstSides(actor, opened.state().rows()) ? Optional.empty()
                : Optional.of(denied(opened, IntakeError.CASE_NOT_ALLOWED));
    }

    /** The row names the evidence the caller tried to check, or on an account's proof the lead's latest evidence on paper. */
    Outcome denied(Opened opened, IntakeError error) {
        OwnerProof tried = opened.proof();
        return new Outcome(null, new IntakeRefusedException(error), tried.isPaper() ? tried
                : proofs.latestPaperOnLead(opened.state().lead().leadId()).orElse(null));
    }

    /** The evidence and the undecided cases, then the landlord record; what a command decides on is read once all are held. */
    Held hold(IntakeState state, OwnerProof evidence) {
        lockWaits.boundWait();
        proofs.lockById(evidence.getId()).orElseThrow();
        support.lockUndecidedCases(state.rowIds());
        LandlordParty party = recordSteps.lock(LandlordPartyId.of(evidence.owner().id())).orElseThrow();
        return new Held(proofs.findById(evidence.getId()).orElseThrow(), party);
    }
}
