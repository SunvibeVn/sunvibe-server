package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.IntakeSuspension;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.RowFacts;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.policy.intake.GateReason;
import vn.sunvibe.property.core.domain.policy.intake.IntakeGate;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeSuspensionDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Computes where a lead's intake stands (property-create intake spec 4.1, 4.4, 4.10). Reads only: it stores nothing, so a GET
 * changes no intake, request, proof or case, and a command runs it after its locks to decide on fresh rows.
 */
@Component
@RequiredArgsConstructor
public class IntakeEvaluator {

    /** D5-12: these kinds on the source of a result leave inventory only reconciliation can put right (property-create BR-20). */
    private static final Set<String> RECONCILIATION_KINDS = Set.of("WRONG_ASSET", "WRONG_OWNER");
    private static final String EVIDENCE_GONE = "EVIDENCE_GONE";

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerRequestDomainRepository requests;
    private final OwnerProofDomainRepository proofs;
    private final DuplicateCaseDomainRepository cases;
    private final IntakeSuspensionDomainRepository suspensions;
    private final InventoryReadRepository inventory;
    private final IntakeSourcePort sources;
    private final IntakeLeadPort leads;
    private final IntakeOwners owners;
    private final CaseOwnerAnswerDomainRepository answers;

    public IntakeState read(IntakeLead lead, Instant now) {
        Optional<IntakeSource> source = sources.currentSource(lead.leadId(), lead.intentCycle());
        List<IntakeSource.MarkedRevision> marks = sources.markedRevisions(lead.leadId());
        List<InventoryIntake> rows = intakes.findByLeadId(lead.leadId());
        SourceFacts sourceFacts = sourceFacts(lead, source);
        InventoryIntake current = CurrentRowPolicy.current(rows, sourceFacts).orElse(null);
        InventoryIntake latestCompleted = CurrentRowPolicy.latestCompleted(rows).orElse(null);
        List<IntakeSuspension> ofLead = suspensions.findByLeadId(lead.leadId());

        OwnerRequest latestRequest = null;
        OwnerProof proof = null;
        boolean proofLive = false;
        boolean onPaper = false;
        IntakeStatus effective = null;
        List<CaseFacts> caseFacts = List.of();
        List<Reading> readings = List.of();
        Optional<String> forced = Optional.empty();
        if (current != null) {
            List<OwnerRequest> ofRow = requests.findByIntakeId(current.getId());
            latestRequest = ofRow.isEmpty() ? null : ofRow.getLast();
            proof = proofs.findInForce(current.getId()).orElse(null);
            proofLive = proofLive(proof, current);
            onPaper = onPaper(current, proof);
            caseFacts = caseFacts(current);
            List<CaseFacts> waitingOnThisRow = caseFacts.stream()
                    .filter(facts -> CasePolicy.waitingIntake(facts.row()).equals(current.getId())).toList();
            List<CaseFacts> sameAsset = waitingOnThisRow.stream()
                    .filter(facts -> facts.row().decidedAs(CaseOutcome.SAME_ASSET)).toList();
            readings = caseFacts.stream().map(facts -> waitingOnThisRow.contains(facts) ? CasePolicy.readAmong(facts, sameAsset)
                    : readingFor(current.getId(), facts)).toList();
            forced = CasePolicy.forcedProperty(waitingOnThisRow);
            boolean waiting = readings.contains(Reading.WAITING);
            boolean openOrWaiting = waiting || readings.contains(Reading.OPEN);
            boolean expired = latestRequest != null && !now.isBefore(latestRequest.getExpiresAt());
            effective = CurrentRowPolicy.effectiveStatus(current.getStatus(), new RowFacts(
                    CurrentRowPolicy.sourceLive(current, sourceFacts) || current.getStatus() == IntakeStatus.COMPLETED,
                    expired, proofLive, openOrWaiting, waiting, proof != null && proof.isPaper())).orElse(null);
        }
        List<GateReason> gate = IntakeGate.reasons(new IntakeGate.Facts(lead.intent(), lead.status(), source.isPresent(),
                source.map(IntakeSource::usable).orElse(false), source.map(IntakeEvaluator::assetType).orElse(null),
                source.map(IntakeEvaluator::scope).orElse(null),
                reconciliationRequired(latestCompleted, rows, marks), wholeLeadRestricted(ofLead)));
        return new IntakeState(lead, source, marks, rows, sourceFacts, current, effective, latestRequest, proof, proofLive,
                onPaper, caseFacts, readings, forced, latestCompleted, ofLead, gate);
    }

    /** The open rows of the lead whose source died: the next accepted command abandons them (property-create intake spec 4.1). */
    public List<InventoryIntake> deadOpenRows(IntakeState state) {
        return state.rows().stream().filter(row -> row.getStatus().isOpen()
                && !CurrentRowPolicy.sourceLive(row, state.sourceFacts())).toList();
    }

    /** {@link IntakeState#onPaper}; the proof that a completed row names is read only when none is in force. */
    private boolean onPaper(InventoryIntake row, OwnerProof inForceOrNull) {
        if (inForceOrNull != null) {
            return inForceOrNull.isPaper();
        }
        return row.getStatus() == IntakeStatus.COMPLETED && row.getProofId() != null
                && proofs.findById(row.getProofId()).filter(OwnerProof::isPaper).isPresent();
    }

    /** I-3: in force, on what this row stands on now, and its owner's counter has not moved since. */
    boolean proofLive(OwnerProof proof, InventoryIntake row) {
        if (proof == null) {
            return false;
        }
        ProofBinding binding = new ProofBinding(row.getLeadId(), row.getIntentCycle(), row.getSourceChecklistId(),
                row.scopeHash());
        return proof.isLive(binding, owners.counter(proof.owner()));
    }

    /**
     * property-create intake spec 4.10: an open row whose source and proof are live, as a competing intake must be. Evidence on
     * paper competes from its acceptance on (property-create paper-owner spec 4.10).
     */
    public boolean sideLive(InventoryIntake row) {
        return row.getStatus().isOpen() && proofs.findInForce(row.getId())
                .filter(proof -> !proof.isPaper() || proof.accepted()).filter(this::isLiveNow).isPresent();
    }

    /** I-3 for a proof of any lead: live on its own row, whose source still stands, so it dies with its lead. */
    public boolean isLiveNow(OwnerProof proof) {
        if (!proof.inForce()) {
            return false;
        }
        InventoryIntake row = intakes.findById(proof.getIntakeId())
                .orElseThrow(() -> new IllegalStateException("A proof names a row that does not exist."));
        SourceFacts facts = sourceFactsOf(row);
        return CurrentRowPolicy.sourceLive(row, facts) && proofLive(proof, row);
    }

    /** The cases of a row on its scope, on either side of a pair (property-create intake spec 4.10). */
    public List<CaseFacts> caseFacts(InventoryIntake row) {
        String scope = row.scopeHash();
        List<CaseFacts> facts = new ArrayList<>();
        for (DuplicateCase item : cases.findForIntake(row.getId())) {
            boolean thisSide = item.getIntakeId().equals(row.getId()) ? scope.equals(item.getScopeHash())
                    : scope.equals(item.getCandidateScopeHash());
            if (thisSide) {
                facts.add(sides(item));
            }
        }
        return withAnswers(facts, CaseOwnerAnswerPolicy::recordOnASide);
    }

    /** One case with both sides read as they stand now. */
    public CaseFacts caseFacts(DuplicateCase item) {
        return withAnswers(List.of(sides(item)), CaseOwnerAnswerPolicy::recordOnASide).getFirst();
    }

    /**
     * One case as the question about its two owners reads it (property-create paper-owner spec 4.10): beside
     * {@link #caseFacts(DuplicateCase)} it knows the owner of an open winner, for one read of the winner's lead.
     */
    public CaseFacts answerFacts(DuplicateCase item) {
        return withAnswers(List.of(openWinnerKnown(sides(item))), facts -> true).getFirst();
    }

    /** Whether ruling that both sides of an undecided case are one home needs an answer about their owners. */
    public boolean asksWith(DuplicateCase undecided, String proceedingIntakeIdOrNull) {
        return CaseOwnerAnswerPolicy.asks(openWinnerKnown(sides(undecided.ifSameAsset(proceedingIntakeIdOrNull))));
    }

    /** The evidence that tells who the owner of this open side is, should the other side wait for it; none while nobody knows. */
    public Optional<OwnerProof> evidenceIfItGoesOn(Side side) {
        return side.live() && !side.completed() ? evidenceOfOpenSide(rowOf(side.intakeId())) : Optional.empty();
    }

    /** The decided pairs that hold this intake with its selection of now, read the same way. */
    public List<CaseFacts> pairsHolding(InventoryIntake waiting) {
        String scope = waiting.scopeHash();
        List<CaseFacts> pairs = cases.findForIntake(waiting.getId()).stream()
                .filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET) && CasePolicy.waitingIntake(item).equals(waiting.getId())
                        && CasePolicy.waitingScope(item).equals(scope))
                .map(item -> openWinnerKnown(sides(item))).toList();
        return withAnswers(pairs, facts -> true);
    }

    /** Whether a manager has to say something about the owners of this case now (property-create paper-owner spec 4.10). */
    public boolean answerDue(DuplicateCase item) {
        return item.decidedAs(CaseOutcome.SAME_ASSET)
                && !CaseOwnerAnswerPolicy.due(answerFacts(item), pairsHolding(rowOf(CasePolicy.waitingIntake(item)))).isEmpty();
    }

    /** The decided pairs in which any of these intakes waits, in whatever selection. They do without an open winner's owner. */
    public List<CaseFacts> pairsWaiting(List<InventoryIntake> ofTheLead) {
        Set<String> ids = ofTheLead.stream().map(InventoryIntake::getId).collect(Collectors.toSet());
        return withAnswers(cases.findForIntakes(ids).stream().filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET)
                && ids.contains(CasePolicy.waitingIntake(item))).map(this::sides).toList(), facts -> true);
    }

    private CaseFacts openWinnerKnown(CaseFacts facts) {
        DuplicateCase row = facts.row();
        if (!row.decidedAs(CaseOutcome.SAME_ASSET) || !CasePolicy.openWinnerLive(facts)) {
            return facts;
        }
        return new CaseFacts(row, facts.side(), facts.candidateOrNull(), facts.propertyOwnerOrNull(),
                evidenceOfOpenSide(rowOf(row.getProceedingIntakeId())).map(OwnerProof::owner).orElse(null),
                facts.waitingProofs(), facts.answers(), facts.canBind());
    }

    /**
     * The evidence in force of an open intake when it tells who the owner is: an account always, a landlord record once evidence
     * of this intake for it was accepted and not cancelled. So a correction that waits for its check changes nothing.
     */
    private Optional<OwnerProof> evidenceOfOpenSide(InventoryIntake row) {
        List<OwnerProof> ofIntake = proofs.findByLeadId(row.getLeadId()).stream()
                .filter(proof -> proof.getIntakeId().equals(row.getId())).toList();
        return ofIntake.stream().filter(OwnerProof::inForce).filter(inForce -> !inForce.isPaper() || ofIntake.stream()
                .anyMatch(proof -> proof.accepted() && proof.owner().equals(inForce.owner()))).findFirst();
    }

    /**
     * The id of the proof that the owner of a decided pair's other side is read from, as {@link #answerFacts} knows them: what
     * the row of a completed winner names, or the evidence of an open one. None for a home that the case names itself, and
     * while nobody knows that owner.
     */
    public Optional<String> otherProof(CaseFacts facts) {
        if (facts.row().onProperty()) {
            return Optional.empty();
        }
        InventoryIntake winner = rowOf(facts.row().getProceedingIntakeId());
        if (winner.getStatus() == IntakeStatus.COMPLETED) {
            return Optional.of(winner.getProofId());
        }
        return facts.otherOwnerOrNull() == null ? Optional.empty() : evidenceOfOpenSide(winner).map(OwnerProof::getId);
    }

    /**
     * What managers said about the two owners, and the proofs they spoke of, for each of these decided pairs that is asked for
     * (property-create paper-owner spec 4.10). A reading asks where an owner is a landlord record, or a home has an owner
     * nobody knows: two accounts cost no statement. It does without the owner of an open winner, because such a pair waits or
     * is over, whoever that owner is.
     */
    private List<CaseFacts> withAnswers(List<CaseFacts> cases, Predicate<CaseFacts> readByAnswers) {
        List<String> asked = cases.stream().filter(facts -> facts.row().decidedAs(CaseOutcome.SAME_ASSET))
                .filter(readByAnswers).map(facts -> facts.row().getId()).toList();
        if (asked.isEmpty()) {
            return List.copyOf(cases);
        }
        Map<String, List<CaseOwnerAnswer>> byCase = answers.findByCaseIds(asked).stream()
                .collect(Collectors.groupingBy(CaseOwnerAnswer::caseId));
        Map<String, WaitingIntake> waiting = new HashMap<>();
        return cases.stream().map(facts -> {
            DuplicateCase row = facts.row();
            if (!asked.contains(row.getId())) {
                return facts;
            }
            WaitingIntake intake = waiting.computeIfAbsent(CasePolicy.waitingIntake(row), this::waitingIntake);
            return new CaseFacts(row, facts.side(), facts.candidateOrNull(), facts.propertyOwnerOrNull(),
                    facts.otherOwnerOrNull(), intake.proofs(), byCase.getOrDefault(row.getId(), List.of()),
                    CurrentRowPolicy.answerCanBind(intake.row(), CasePolicy.waitingScope(row), intake.rowsOfLead(),
                            intake.source()));
        }).toList();
    }

    /** The intake that a decided pair holds, with what an answer needs to know of its lead. */
    private record WaitingIntake(InventoryIntake row, List<InventoryIntake> rowsOfLead, SourceFacts source,
                                 List<OwnerProof> proofs) {
    }

    private WaitingIntake waitingIntake(String intakeId) {
        InventoryIntake row = rowOf(intakeId);
        return new WaitingIntake(row, intakes.findByLeadId(row.getLeadId()), sourceFactsOf(row),
                proofs.findByLeadId(row.getLeadId()));
    }

    private CaseFacts sides(DuplicateCase item) {
        Side side = side(item.getIntakeId(), item.getScopeHash(), item);
        Side candidate = item.getCandidateIntakeId() == null ? null
                : side(item.getCandidateIntakeId(), item.getCandidateScopeHash(), item);
        String named = item.onProperty() ? item.getCandidatePropertyId() : completedWinnerResult(item, side, candidate);
        OwnerRef owner = named == null ? null : owners.ownerOf(inventory.property(named).orElse(null));
        return new CaseFacts(item, side, candidate, owner);
    }

    private static String completedWinnerResult(DuplicateCase item, Side side, Side candidate) {
        if (item.getProceedingIntakeId() == null) {
            return null;
        }
        Side winner = item.getProceedingIntakeId().equals(side.intakeId()) ? side : candidate;
        return winner.completed() ? winner.resultPropertyIdOrNull() : null;
    }

    /** A DECIDED case holds or forces only its waiting intake; for the other side it is over (property-create intake spec 4.10). */
    public static Reading readingFor(String intakeId, CaseFacts facts) {
        Reading reading = CasePolicy.read(facts);
        boolean decided = facts.row().getStatus() == CaseStatus.DECIDED;
        return decided && !CasePolicy.waitingIntake(facts.row()).equals(intakeId) ? Reading.RELEASED : reading;
    }

    private Side side(String intakeId, String pairScope, DuplicateCase item) {
        InventoryIntake row = rowOf(intakeId);
        if (row.getStatus() == IntakeStatus.COMPLETED) {
            return new Side(intakeId, intakeId.equals(item.getProceedingIntakeId()), true, null, row.getResultPropertyId());
        }
        if (!row.getStatus().isOpen() || !pairScope.equals(row.scopeHash())) {
            return new Side(intakeId, false, false, null, null);
        }
        SourceFacts facts = sourceFactsOf(row);
        OwnerProof proof = proofs.findInForce(intakeId).orElse(null);
        boolean live = CurrentRowPolicy.sourceLive(row, facts) && proofLive(proof, row);
        OwnerRef checked = live && proof.accepted() ? proof.owner() : null;
        return new Side(intakeId, live, false, checked, null);
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId)
                .orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    private SourceFacts sourceFactsOf(InventoryIntake row) {
        IntakeLead lead = leads.systemFacts(List.of(row.getLeadId())).get(row.getLeadId());
        return sourceFacts(lead, sources.currentSource(lead.leadId(), lead.intentCycle()));
    }

    public static SourceFacts sourceFacts(IntakeLead lead, Optional<IntakeSource> source) {
        return sourceFacts(lead, source.map(IntakeSource::revisionId).orElse(null),
                source.map(IntakeSource::reasonOrNull).orElse(null));
    }

    static SourceFacts sourceFacts(IntakeLead lead, String revisionIdOrNull, String reasonOrNull) {
        return new SourceFacts(revisionIdOrNull, EVIDENCE_GONE.equals(reasonOrNull), lead.intentCycle(), lead.closed());
    }

    /** property-create intake spec 4.11: an unreleased suspension of the whole lead. */
    public static boolean wholeLeadRestricted(List<IntakeSuspension> suspensions) {
        return suspensions.stream().anyMatch(item -> item.isActive() && item.onWholeLead());
    }

    /**
     * D5-12, property-create BR-20: a WRONG_ASSET or WRONG_OWNER mark needs reconciliation. A missing or unknown kind does
     * not, and reads without a throw (SV-215).
     */
    public static boolean reconciliationKind(String kindOrNull) {
        return kindOrNull != null && RECONCILIATION_KINDS.contains(kindOrNull);
    }

    public static AssetType assetType(IntakeSource source) {
        return source.assetTypeOrNull() == null ? null : AssetType.valueOf(source.assetTypeOrNull());
    }

    public static RentalLayout scope(IntakeSource source) {
        return RentalLayout.valueOf(source.rentalScope());
    }

    /**
     * D5-12, property-create BR-20: the source of the lead's result carries a wrong-asset or wrong-owner mark, or a manager
     * ruled the result out, so no legal target is left and nothing lifts it.
     */
    private boolean reconciliationRequired(InventoryIntake latestCompleted, List<InventoryIntake> rows,
                                           List<IntakeSource.MarkedRevision> marks) {
        if (latestCompleted == null) {
            return false;
        }
        boolean wrongSource = marks.stream().anyMatch(mark -> mark.revisionId().equals(latestCompleted.getSourceChecklistId())
                && reconciliationKind(mark.kind()));
        return wrongSource || ruledOut(latestCompleted, rows);
    }

    /**
     * A DIFFERENT_ASSET ruling against the result on any intake made after it, whatever that row's scope or state (SV-302).
     * A ruling on an earlier row does not count: it binds its own intake and scope (property-create intake spec 4.7), and the
     * lead linked to the property lawfully after it. A completed row takes no ruling, because its open case reads closed.
     */
    private boolean ruledOut(InventoryIntake latestCompleted, List<InventoryIntake> rows) {
        Set<String> laterRows = rows.stream().filter(row -> row.getIntakeNo() > latestCompleted.getIntakeNo())
                .map(InventoryIntake::getId).collect(Collectors.toSet());
        return cases.findForIntakes(laterRows).stream().anyMatch(item -> laterRows.contains(item.getIntakeId())
                && item.getStatus() == CaseStatus.DECIDED && item.getOutcome() == CaseOutcome.DIFFERENT_ASSET
                && Objects.equals(item.getCandidatePropertyId(), latestCompleted.getResultPropertyId()));
    }

}
