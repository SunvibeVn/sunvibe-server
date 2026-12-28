package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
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
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Where the evidence on paper of a lead's current row stands, as its assignee reads it (property-create paper-owner spec 5.3). */
@Component
@RequiredArgsConstructor
class PaperOwnerAssembler {

    /** The form of an id: no other text reaches the database, which refuses a NUL character. */
    private static final Pattern ID = Pattern.compile("[0-9A-Za-z-]{1,26}");

    private static final Comparator<OwnerProof> BY_ACCEPTANCE = Comparator.comparing(OwnerProof::getOwnerCheckAt)
            .thenComparing(OwnerProof::getId);

    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final DuplicateCaseDomainRepository cases;
    private final CaseOwnerAnswerDomainRepository answers;
    private final LandlordStopChecks stops;

    /**
     * @param view the part of the block
     * @param held the evidence stands, so the assignee has nothing to record
     */
    record Reading(IntakeBlockView.PaperOwner view, boolean held) {
    }

    Reading read(IntakeState state) {
        OwnerProof latest = latest(state);
        boolean held = counts(latest) && stops.held(state, latest);
        PaperOwnerState paperState = state(state, latest);
        if (latest == null) {
            return new Reading(new IntakeBlockView.PaperOwner(paperState.name(), null, null, null), false);
        }
        PaperEvidence evidence = latest.evidenceOrNull();
        return new Reading(new IntakeBlockView.PaperOwner(paperState.name(), refusalReason(paperState, evidence),
                evidence.documentType().name(), evidence.documentDate()), held);
    }

    /** The latest evidence of the lead's current row, in any state; null without a current row or without any. */
    OwnerProof latest(IntakeState state) {
        return state.currentOrNull() == null ? null : proofs.latestPaperOnRow(state.currentOrNull().getId()).orElse(null);
    }

    /** The acceptance of these proofs that was made last and was not cancelled, whether or not it is still in force. */
    static Optional<OwnerProof> latestAcceptance(List<OwnerProof> ofLead) {
        return ofLead.stream().filter(OwnerProof::isPaper).filter(OwnerProof::accepted)
                .max(BY_ACCEPTANCE);
    }

    /**
     * Of these proofs of a lead the one that a manager asked for by its id, or the latest acceptance, if there is one.
     *
     * @throws IntakeRefusedException NOT_FOUND for an id that names no acceptance among them, or a cancelled one
     */
    static Optional<OwnerProof> acceptance(List<OwnerProof> ofLead, String proofIdOrNull) {
        if (proofIdOrNull == null) {
            return latestAcceptance(ofLead);
        }
        return Optional.of(ofLead.stream().filter(OwnerProof::isPaper).filter(OwnerProof::accepted)
                .filter(proof -> proof.getId().equals(proofIdOrNull)).findFirst()
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND)));
    }

    /** The latest acceptance of each landlord that this lead spoke for beside the one of {@code shown}, the last one first. */
    static List<OwnerProof> acceptancesOfOthers(List<OwnerProof> ofLead, OwnerProof shown) {
        return ofLead.stream().filter(OwnerProof::isPaper).filter(OwnerProof::accepted)
                .filter(proof -> !proof.owner().equals(shown.owner()))
                .collect(Collectors.toMap(OwnerProof::owner, Function.identity(), BinaryOperator.maxBy(BY_ACCEPTANCE)))
                .values().stream().sorted(BY_ACCEPTANCE.reversed()).toList();
    }

    /**
     * The lead's acceptance with this id, for a command about its landlord.
     *
     * @throws IntakeRefusedException NOT_FOUND for an id that names none of this lead, or a cancelled one
     */
    OwnerProof accepted(String leadId, String proofId) {
        return Optional.of(evidence(leadId, proofId)).filter(OwnerProof::accepted)
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
    }

    /**
     * The lead's evidence on paper with this id, in whatever state.
     *
     * @throws IntakeRefusedException NOT_FOUND for an id that names none of this lead
     */
    OwnerProof evidence(String leadId, String proofId) {
        return Optional.of(proofId).filter(ID.asMatchPredicate()).flatMap(id -> proofs.findOnLead(leadId, id))
                .filter(OwnerProof::isPaper).orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
    }

    /** Where the latest evidence of the current row stands. */
    PaperOwnerState state(IntakeState state, OwnerProof latestOrNull) {
        boolean byAccountOnly = latestOrNull != null && stops.stoppedByAccountOnly(latestOrNull);
        LandlordStandingFacts record = latestOrNull != null && showsRecord(latestOrNull, byAccountOnly) ? record(latestOrNull) : null;
        boolean held = counts(latestOrNull) && stops.heldAsShown(state, latestOrNull);
        boolean ended = latestOrNull != null && PaperOwnerStatePolicy.answerCanHaveEnded(latestOrNull, byAccountOnly)
                && endedByAnswer(latestOrNull);
        return PaperOwnerStatePolicy.of(new StateFacts(latestOrNull,
                record != null && record.state() == LandlordPartyState.STOPPED, record != null && record.recheckDue(), held,
                ended, byAccountOnly));
    }

    private static boolean counts(OwnerProof latestOrNull) {
        return latestOrNull != null && latestOrNull.accepted() && latestOrNull.inForce();
    }

    /**
     * What is stored about the landlord shows for accepted evidence in force, and nothing of it before. A stop that only an
     * account put on the evidence leaves it shown, or its absence would tell what the state does not (PL-48).
     */
    boolean showsRecord(OwnerProof evidence) {
        return showsRecord(evidence, stops.stoppedByAccountOnly(evidence));
    }

    private static boolean showsRecord(OwnerProof evidence, boolean stoppedByAccountOnly) {
        return counts(evidence) || stoppedByAccountOnly && evidence.getVoidedAt() == null;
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
