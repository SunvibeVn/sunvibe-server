package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.service.intake.LandlordReturnChecks.StoppedHomes;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContextUseCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Use Case Implementation - what a checker reads before calling the landlord (property-create paper-owner spec 5.2, 7.2). No
 * surrounding transaction on purpose: the read and its access log row are one, and the row of a denied checker follows in a
 * second one, so that the refusal goes out whatever becomes of its row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaperCheckContextService implements PaperCheckContextUseCase {

    private static final String READ = "PAPER_CHECK_READ";

    private final TransactionTemplate transaction;
    private final CommandTransaction commands;
    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final OwnerPathChecks ownerPaths;
    private final LandlordCheckerChecks checkers;
    private final LandlordRecordChecks records;
    private final LandlordReturnChecks returns;
    private final LandlordStopChecks stopTimes;
    private final LandlordStopAssembler stopEntries;
    private final InventoryReadRepository inventory;
    private final CaseAnswerSteps caseAnswers;
    private final LandlordAttemptChecks attempts;
    private final CheckSignalAssembler signals;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    @Override
    public PaperCheckContext read(String leadId, IntakeActor actor, String proofIdOrNull) {
        Outcome outcome = transaction.execute(status -> readOrDenied(leadId, actor, proofIdOrNull));
        if (outcome.contextOrNull() == null) {
            logDenial(leadId, actor, outcome.deniedEvidenceOrNull());
            throw new IntakeRefusedException(IntakeError.OWNER_CHECK_NOT_ALLOWED);
        }
        return outcome.contextOrNull();
    }

    /** Evidence is looked for first, so it is found on an earlier row and after the path has closed too. */
    private Outcome readOrDenied(String leadId, IntakeActor actor, String proofIdOrNull) {
        IntakeLead lead = leads.findVisible(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        Instant now = IntakeCommandSupport.now();
        IntakeState state = evaluator.readToShow(lead, now);
        // The part in the lead comes before the evidence that is named, so who has one learns nothing about an id
        if (proofIdOrNull != null && !checkers.mayCheck(actor, lead, null)) {
            return new Outcome(null, proofs.latestPaperOnLead(leadId).orElse(null));
        }
        List<OwnerProof> ofLead = proofs.findByLeadId(leadId);
        OwnerProof proof = proofIdOrNull != null ? named(ofLead, proofIdOrNull) : shown(state, ofLead).orElse(null);
        if (!checkers.mayCheck(actor, lead, proof)) {
            return new Outcome(null, proof != null ? proof : proofs.latestPaperOnLead(leadId).orElse(null));
        }
        if (proof == null) {
            ownerPaths.requirePaper(state);
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        // The rows behind the cases are read together, so before the access log row is written
        boolean bound = caseAnswers.bindsToShow(state, proof);
        trail.recordLandlordAccess(actor.userId(), leadId, proof.getIntakeId(), proof.owner().id(), READ, now);
        return new Outcome(context(state, proof, ofLead, actor, bound), null);
    }

    /** Evidence that a checker can still do something about: it waits, or it was accepted and not cancelled. */
    private static boolean open(OwnerProof proof) {
        return proof.isPaper() && (proof.waitsForCheck() || proof.accepted());
    }

    private static OwnerProof named(List<OwnerProof> ofLead, String proofId) {
        return ofLead.stream().filter(PaperCheckContextService::open).filter(proof -> proof.getId().equals(proofId)).findFirst()
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
    }

    /** What waits on the current row, else what was recorded last on another one, else the latest acceptance. */
    private static Optional<OwnerProof> shown(IntakeState state, List<OwnerProof> ofLead) {
        if (state.proofOrNull() != null && state.proofOrNull().waitsForCheck()) {
            return Optional.of(state.proofOrNull());
        }
        return ofLead.stream().filter(OwnerProof::waitsForCheck).reduce((earlier, later) -> later)
                .or(() -> PaperOwnerAssembler.latestAcceptance(ofLead));
    }

    private PaperCheckContext context(IntakeState state, OwnerProof proof, List<OwnerProof> ofLead, IntakeActor actor,
                                      boolean bound) {
        String leadId = state.lead().leadId();
        PaperEvidence evidence = proof.evidenceOrNull();
        LandlordParty party = parties.findById(LandlordPartyId.of(evidence.partyId())).orElseThrow();
        InventoryIntake row = state.rows().stream().filter(item -> item.getId().equals(proof.getIntakeId())).findFirst()
                .orElseThrow();
        LeadPhone leadPhone = records.leadPhone(leadId, party);
        String typedName = evidence.nameOnDocumentOrNull();
        String typedPhone = evidence.typedPhoneOrNull();
        StoppedHomes stopped = returns.of(state, party);
        boolean inUse = records.used(party);
        return new PaperCheckContext(proof.getId(), row.getVersion(), party.getVersion(), PaperCheckPolicy.QUESTION_VERSION,
                proof.accepted(), onCurrentRow(state, proof),
                state.gateReasons().isEmpty(), party.getRecheckSince() != null, !proof.sameCounter(party.getStops()),
                stopTimes.earliestAfter(state, party.getId().getValue()).orElse(null),
                state.latestCompletedOrNull() != null ? null : inventory.latestStopOnHomes(party.getId().getValue()).orElse(null),
                trail.latestOnLead(leadId, OwnerConfirmationService.OWNER_WITHDRAWN_EVENT).orElse(null),
                stopEntries.withdrawals(leadId), party.getStops() > 0,
                PaperCheckPolicy.countingRefusalUsed(ofLead, actor.userId()), records.phoneNotAccepted(party),
                bound,
                evidence.documentType().name(), evidence.documentDate(), evidence.fileReference(), evidence.recordedAt(),
                typedName, typedPhone, inUse, party.getFullName(), party.getPhone(),
                typedName != null && !typedName.equals(party.getFullName()),
                typedPhone != null && !typedPhone.equals(party.getPhone()), party.getPendingName(), party.getPendingPhone(),
                typedName == null || inUse ? party.getFullName() : typedName, leadPhone.sameAsRecord(),
                PaperCheckPolicy.unusable(leadPhone).isEmpty(),
                PaperCheckPolicy.unusable(leadPhone).map(LeadPhoneReason::name).orElse(null),
                new PaperCheckContext.Return(stopped.ownHome(), stopped.codes()), others(state, proof, ofLead),
                signals.ofPaper(state.lead(), proof, party, ofLead, actor), refusals(ofLead));
    }

    private static boolean onCurrentRow(IntakeState state, OwnerProof proof) {
        return state.currentOrNull() != null && proof.getIntakeId().equals(state.currentOrNull().getId());
    }

    private static List<PaperCheckContext.Evidence> others(IntakeState state, OwnerProof shown, List<OwnerProof> ofLead) {
        return ofLead.stream().filter(PaperCheckContextService::open).filter(proof -> !proof.getId().equals(shown.getId()))
                .map(proof -> new PaperCheckContext.Evidence(proof.getId(), proof.accepted(), onCurrentRow(state, proof))).toList();
    }

    private static List<PaperCheckContext.Refusal> refusals(List<OwnerProof> ofLead) {
        return ofLead.stream().filter(item -> item.getOwnerCheck() == OwnerCheckState.REFUSED)
                .map(PaperCheckContextService::refusal).toList();
    }

    private static PaperCheckContext.Refusal refusal(OwnerProof refused) {
        PaperEvidence evidence = refused.evidenceOrNull();
        return new PaperCheckContext.Refusal(refused.getOwnerCheckAt(),
                evidence == null ? null : evidence.refusalReasonOrNull().name(),
                evidence == null ? null : evidence.leadSentByOrNull(), refused.getOwnerCheckBasis());
    }

    /** A lead that never had evidence on paper holds nothing that somebody tried to check. */
    private void logDenial(String leadId, IntakeActor actor, OwnerProof evidenceOrNull) {
        if (evidenceOrNull == null) {
            return;
        }
        try {
            commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                attempts.logDenial(actor.userId(), leadId, evidenceOrNull, IntakeCommandSupport.now());
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("The access log row {} was not stored: {}", LandlordAttemptChecks.CHECK_DENIED, e.getClass().getSimpleName());
        }
    }

    /** @param deniedEvidenceOrNull what a denied checker tried to read about; null when the lead never had any */
    private record Outcome(PaperCheckContext contextOrNull, OwnerProof deniedEvidenceOrNull) {
    }
}
