package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.model.party.PaperOwnerState;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperOwnerStatePolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperOwnerStatePolicy.StateFacts;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Where the evidence on paper of a lead's current row stands, as its assignee reads it (property-create paper-owner spec 5.3). */
@Component
@RequiredArgsConstructor
class PaperOwnerAssembler {

    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final DuplicateCaseDomainRepository cases;
    private final CaseOwnerAnswerDomainRepository answers;

    /** The part of the block. */
    IntakeBlockView.PaperOwner block(IntakeState state) {
        OwnerProof latest = latest(state);
        PaperOwnerState paperState = state(state, latest);
        if (latest == null) {
            return new IntakeBlockView.PaperOwner(paperState.name(), null, null, null);
        }
        PaperEvidence evidence = latest.evidenceOrNull();
        return new IntakeBlockView.PaperOwner(paperState.name(), refusalReason(paperState, evidence),
                evidence.documentType().name(), evidence.documentDate());
    }

    /** The latest evidence of the lead's current row, in any state; null without a current row or without any. */
    OwnerProof latest(IntakeState state) {
        return state.currentOrNull() == null ? null : proofs.latestPaperOnRow(state.currentOrNull().getId()).orElse(null);
    }

    /** The acceptance of these proofs that was made last and was not cancelled, whether or not it is still in force. */
    static Optional<OwnerProof> latestAcceptance(List<OwnerProof> ofLead) {
        return ofLead.stream().filter(OwnerProof::isPaper).filter(OwnerProof::accepted)
                .max(Comparator.comparing(OwnerProof::getOwnerCheckAt).thenComparing(OwnerProof::getId));
    }

    /** The record is read only for accepted evidence in force: nothing about it shows before. */
    PaperOwnerState state(IntakeState state, OwnerProof latestOrNull) {
        boolean counts = latestOrNull != null && latestOrNull.accepted() && latestOrNull.inForce();
        LandlordStandingFacts record = counts ? record(latestOrNull) : null;
        boolean standing = counts && state.proofLive();
        boolean kept = standing && state.currentOrNull().getStatus() == IntakeStatus.COMPLETED
                && latestOrNull.getId().equals(state.currentOrNull().getProofId());
        boolean ended = latestOrNull != null && PaperOwnerStatePolicy.answerCanHaveEnded(latestOrNull)
                && endedByAnswer(latestOrNull);
        return PaperOwnerStatePolicy.of(new StateFacts(latestOrNull,
                record != null && record.state() == LandlordPartyState.STOPPED, record != null && record.recheckDue(), standing,
                kept, ended));
    }

    /**
     * An answer in a case that holds this intake, with whatever selection, carries the very time at which it ended the evidence.
     * Every command that ends evidence takes its time under the lock of the lead, so no other one has the same time. The
     * answer need not speak of this evidence or its landlord: it can end what came later, or let another answer end it.
     */
    private boolean endedByAnswer(OwnerProof evidence) {
        List<String> holding = cases.findForIntake(evidence.getIntakeId()).stream()
                .filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET)
                        && CasePolicy.waitingIntake(item).equals(evidence.getIntakeId()))
                .map(DuplicateCase::getId).toList();
        return answers.findByCaseIds(holding).stream().anyMatch(answer -> answer.answeredAt().equals(evidence.getVoidedAt()));
    }

    static String refusalReason(PaperOwnerState state, PaperEvidence evidence) {
        return state == PaperOwnerState.REFUSED ? evidence.refusalReasonOrNull().name() : null;
    }

    private LandlordStandingFacts record(OwnerProof evidence) {
        return parties.findStandings(List.of(LandlordPartyId.of(evidence.owner().id()))).stream().findFirst().orElse(null);
    }
}
