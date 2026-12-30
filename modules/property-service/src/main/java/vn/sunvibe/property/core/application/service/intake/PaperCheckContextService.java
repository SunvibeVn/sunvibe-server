package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.service.intake.AccountConfirmationChecks.OfLead;
import vn.sunvibe.property.core.application.service.intake.LandlordReturnChecks.StoppedHomes;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.PaperCheckContextBuilder;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContextUseCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.policy.intake.OldConfirmationPolicy;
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
    private final LandlordRecheckAssembler rechecks;
    private final InventoryReadRepository inventory;
    private final CaseAnswerSteps caseAnswers;
    private final AccountConfirmationChecks confirmations;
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
            throw new IntakeRefusedException(outcome.errorOrNull());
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
            return Outcome.denied(IntakeError.OWNER_CHECK_NOT_ALLOWED, proofs.latestPaperOnLead(leadId).orElse(null));
        }
        List<OwnerProof> ofLead = proofs.findByLeadId(leadId);
        OwnerProof proof = proofIdOrNull != null ? named(ofLead, proofIdOrNull) : shown(state, ofLead).orElse(null);
        IntakeError keptOut = keptOutOrNull(state, actor, proof);
        if (keptOut != null) {
            return recheckOnly(state, actor, proofIdOrNull != null ? proof : PaperOwnerAssembler.latestAcceptance(ofLead).orElse(null),
                    ofLead, now).orElseGet(
                    () -> Outcome.denied(keptOut, proof != null ? proof : proofs.latestPaperOnLead(leadId).orElse(null)));
        }
        if (proof == null) {
            ownerPaths.requirePaper(state);
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        // The rows behind the cases are read together, so before the access log row is written
        boolean bound = caseAnswers.bindsToShow(state, proof);
        trail.recordLandlordAccess(actor.userId(), leadId, proof.getIntakeId(), proof.owner().id(), READ, now);
        LandlordParty party = partyOf(proof);
        boolean mayRecheck = party.getRecheckSince() != null && checkers.mayCheckRecord(actor, party, leadId);
        return Outcome.of(context(new Shown(state, proof, ofLead, party, records.leadPhone(leadId, party)), actor, bound, mayRecheck,
                now));
    }

    /** Whoever may not check this evidence may not read what a check needs: a part in it, or in a side of a ruled pair (PL-47). */
    private IntakeError keptOutOrNull(IntakeState state, IntakeActor actor, OwnerProof evidenceOrNull) {
        if (!checkers.mayCheck(actor, state.lead(), evidenceOrNull)) {
            return IntakeError.OWNER_CHECK_NOT_ALLOWED;
        }
        return evidenceOrNull == null || checkers.independentOfFirstSides(actor, state.rows()) ? null : IntakeError.CASE_NOT_ALLOWED;
    }

    /**
     * Who had a part in the evidence, or in the other side of its case, may still check the landlord's contact (property-create
     * paper-owner spec 5.1): on an acceptance that counts, while the contact waits, and without a part in the landlord's record.
     * Empty for everybody else.
     *
     * @param evidenceOrNull what they named, or the lead's latest acceptance
     */
    private Optional<Outcome> recheckOnly(IntakeState state, IntakeActor actor, OwnerProof evidenceOrNull, List<OwnerProof> ofLead,
                                          Instant now) {
        if (evidenceOrNull == null || !evidenceOrNull.accepted()) {
            return Optional.empty();
        }
        String leadId = state.lead().leadId();
        LandlordParty party = partyOf(evidenceOrNull);
        if (party.getRecheckSince() == null || !checkers.mayCheckRecord(actor, party, leadId)) {
            return Optional.empty();
        }
        trail.recordLandlordAccess(actor.userId(), leadId, evidenceOrNull.getIntakeId(), evidenceOrNull.owner().id(), READ, now);
        return Optional.of(Outcome.of(forRecheck(new Shown(state, evidenceOrNull, ofLead, party, records.leadPhone(leadId, party)),
                true, now).recheckOnly(true).build()));
    }

    private LandlordParty partyOf(OwnerProof proof) {
        return parties.findById(LandlordPartyId.of(proof.owner().id())).orElseThrow();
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

    /**
     * All that somebody reads who may only check the contact: a field that only a check of the evidence needs belongs into
     * {@link #context}, or they would read it too.
     */
    private PaperCheckContextBuilder forRecheck(Shown shown, boolean mayRecheck, Instant now) {
        OwnerProof proof = shown.proof();
        PaperEvidence evidence = proof.evidenceOrNull();
        LandlordParty party = shown.party();
        String leadId = shown.state().lead().leadId();
        InventoryIntake row = shown.state().rows().stream().filter(item -> item.getId().equals(proof.getIntakeId())).findFirst()
                .orElseThrow();
        return PaperCheckContext.builder()
                .proofId(proof.getId()).version(row.getVersion()).landlordVersion(party.getVersion())
                .questionVersion(PaperCheckPolicy.QUESTION_VERSION)
                .accepted(proof.accepted()).onCurrentIntake(onCurrentRow(shown.state(), proof))
                .documentType(evidence.documentType().name()).documentDate(evidence.documentDate())
                .fileReference(evidence.fileReference())
                .storedName(party.getFullName()).storedPhone(party.getPhone())
                .pendingName(party.getPendingName()).pendingPhone(party.getPendingPhone())
                .storedPhoneNotAccepted(records.phoneNotAccepted(party.getPhone()))
                .pendingPhoneNotAccepted(records.phoneNotAccepted(party.getPendingPhone()))
                .sameAsLeadPhone(shown.leadPhone().sameAsRecord())
                .recheckDue(party.getRecheckSince() != null)
                .recheck(rechecks.recheckOrNull(shown.state(), party, mayRecheck, now))
                .phoneReleases(rechecks.phoneReleases(party.getId(), leadId))
                .phoneRestorations(rechecks.phoneRestorations(party.getId(), leadId))
                .otherEvidence(others(shown.state(), proof, shown.ofLead()));
    }

    private PaperCheckContext context(Shown shown, IntakeActor actor, boolean bound, boolean mayRecheck, Instant now) {
        IntakeState state = shown.state();
        OwnerProof proof = shown.proof();
        LandlordParty party = shown.party();
        String leadId = state.lead().leadId();
        PaperEvidence evidence = proof.evidenceOrNull();
        String typedName = evidence.nameOnDocumentOrNull();
        String typedPhone = evidence.typedPhoneOrNull();
        StoppedHomes stoppedHomes = returns.of(state, party);
        Optional<LeadPhoneReason> unusable = PaperCheckPolicy.unusable(shown.leadPhone());
        boolean inUse = records.used(party);
        return forRecheck(shown, mayRecheck, now)
                .recheckOnly(false)
                .gateReady(state.gateReasons().isEmpty()).stopped(!proof.sameCounter(party.getStops()))
                .earliestContactAfter(stopTimes.earliestAfter(state, proof).orElse(null))
                .latestStopOnAnyHome(state.latestCompletedOrNull() != null ? null
                        : inventory.latestStopOnHomes(party.getId().getValue()).orElse(null))
                .accountWithdrawnAt(trail.latestOnLead(leadId, OwnerConfirmationService.OWNER_WITHDRAWN_EVENT).orElse(null))
                .withdrawals(stopEntries.withdrawals(leadId)).landlordStoppedBefore(party.getStops() > 0)
                .countingRefusalUsed(PaperCheckPolicy.countingRefusalUsed(shown.ofLead(), actor.userId()))
                .boundByAnswer(bound).correction(records.correction(proof))
                .recordedAt(evidence.recordedAt()).typedName(typedName).typedPhone(typedPhone).recordInUse(inUse)
                .nameDiffers(typedName != null && !typedName.equals(party.getFullName()))
                .phoneDiffers(typedPhone != null && !typedPhone.equals(party.getPhone()))
                .nameAfterCheck(typedName == null || inUse ? party.getFullName() : typedName)
                .leadPhoneUsable(unusable.isEmpty()).leadPhoneReason(unusable.map(LeadPhoneReason::name).orElse(null))
                .returnAfterWithdrawal(new PaperCheckContext.Return(stoppedHomes.ownHome(), stoppedHomes.codes()))
                .signals(signals.ofPaper(state.lead(), proof, party, shown.ofLead(), actor)).refusals(refusals(shown.ofLead()))
                .accountConfirmations(accountConfirmationsOrNull(shown, actor))
                .build();
    }

    /** Whoever may not answer does not read the answers either, by the same question (spec 4.7, PL-49); the rest stays for them. */
    private PaperCheckContext.AccountConfirmations accountConfirmationsOrNull(Shown shown, IntakeActor actor) {
        IntakeLead lead = shown.state().lead();
        if (!confirmations.mayAnswer(actor, lead, shown.proof())) {
            return null;
        }
        OfLead ofLead = confirmations.read(lead.leadId(), shown.ofLead());
        return new PaperCheckContext.AccountConfirmations(OldConfirmationPolicy.QUESTION_VERSION, ofLead.anyHasSay(),
                confirmations.whyNoYes(shown.state(), shown.proof(), shown.party(), ofLead) == null, ofLead.managerChecked(),
                confirmations.callAfterOrNull(ofLead, shown.party()), confirmations.lastTriedInVain(lead.leadId()).orElse(null),
                ofLead.answers().size(), stopEntries.answers(ofLead));
    }

    private static boolean onCurrentRow(IntakeState state, OwnerProof proof) {
        return state.currentOrNull() != null && proof.getIntakeId().equals(state.currentOrNull().getId());
    }

    private static List<PaperCheckContext.Evidence> others(IntakeState state, OwnerProof shown, List<OwnerProof> ofLead) {
        return ofLead.stream().filter(PaperCheckContextService::open).filter(proof -> !proof.getId().equals(shown.getId()))
                .map(proof -> new PaperCheckContext.Evidence(proof.getId(), proof.accepted(), onCurrentRow(state, proof),
                        proof.owner().equals(shown.owner()))).toList();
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

    /** The evidence that a caller reads about, with what both kinds of answer take from it. */
    private record Shown(IntakeState state, OwnerProof proof, List<OwnerProof> ofLead, LandlordParty party, LeadPhone leadPhone) {
    }

    /**
     * @param errorOrNull          why the checker is denied; null beside a context
     * @param deniedEvidenceOrNull what a denied checker tried to read about; null when the lead never had any
     */
    private record Outcome(PaperCheckContext contextOrNull, IntakeError errorOrNull, OwnerProof deniedEvidenceOrNull) {

        static Outcome of(PaperCheckContext context) {
            return new Outcome(context, null, null);
        }

        static Outcome denied(IntakeError error, OwnerProof evidenceOrNull) {
            return new Outcome(null, error, evidenceOrNull);
        }
    }
}
