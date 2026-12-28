package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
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
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeSuspensionDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Computes where a lead's intake stands (property-create intake spec 4.1, 4.4, 4.10). Reads only: it stores nothing, so a GET
 * changes no intake, request, proof or case, and a command runs it after its locks to decide on fresh rows. The rules stand
 * here once; {@link #read} and {@link #readToShow} differ only in how they get the rows behind the duplicate cases.
 */
@Component
@RequiredArgsConstructor
public class IntakeEvaluator {

    static final String WRONG_ASSET = "WRONG_ASSET";
    /** D5-12: these kinds on the source of a result leave inventory only reconciliation can put right (property-create BR-20). */
    private static final Set<String> RECONCILIATION_KINDS = Set.of(WRONG_ASSET, "WRONG_OWNER");
    private static final String EVIDENCE_GONE = "EVIDENCE_GONE";

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerRequestDomainRepository requests;
    private final OwnerProofDomainRepository proofs;
    private final DuplicateCaseDomainRepository cases;
    private final IntakeSuspensionDomainRepository suspensions;
    private final IntakeSourcePort sources;
    private final IntakeOwners owners;
    private final SingleCaseReads single;
    private final CaseListReads together;

    /** For a command, and for whoever may run inside one: each row behind a case is read when it is asked for. */
    public IntakeState read(IntakeLead lead, Instant now) {
        return read(lead, now, items -> single);
    }

    /**
     * The same for an answer that only shows it: the rows behind the cases of the intake are read together, so that more cases
     * take no more statements, up to {@link SetRead#LIMIT} rows of a kind. Not after a lock or a write of the same transaction.
     * It lets go of nothing that the transaction has loaded.
     */
    public IntakeState readToShow(IntakeLead lead, Instant now) {
        return read(lead, now, together::of);
    }

    private IntakeState read(IntakeLead lead, Instant now, Function<List<DuplicateCase>, CaseReads> readsOf) {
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
            caseFacts = caseFacts(current, readsOf);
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
        return proof != null && proofLive(proof, row, owners.counter(proof.owner()));
    }

    /** The same with the counter at hand, as {@link LiveProofs} has it for many proofs; the row's source is asked apart. */
    static boolean proofLive(OwnerProof proof, InventoryIntake row, int counterOfOwner) {
        ProofBinding binding = new ProofBinding(row.getLeadId(), row.getIntentCycle(), row.getSourceChecklistId(),
                row.scopeHash());
        return proof.isLive(binding, counterOfOwner);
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
        return CurrentRowPolicy.sourceLive(row, single.sourceFacts(row)) && proofLive(proof, row);
    }

    /** The cases of a row on its scope, on either side of a pair (property-create intake spec 4.10), for a command. */
    public List<CaseFacts> caseFacts(InventoryIntake row) {
        return caseFacts(row, items -> single);
    }

    private List<CaseFacts> caseFacts(InventoryIntake row, Function<List<DuplicateCase>, CaseReads> readsOf) {
        String scope = row.scopeHash();
        List<DuplicateCase> ofScope = cases.findForIntake(row.getId()).stream().filter(item -> scope.equals(
                item.getIntakeId().equals(row.getId()) ? item.getScopeHash() : item.getCandidateScopeHash())).toList();
        CaseReads reads = readsOf.apply(ofScope);
        return withAnswers(ofScope.stream().map(item -> sides(item, reads)).toList(), CaseOwnerAnswerPolicy::recordOnASide, reads);
    }

    /** One case with both sides read as they stand now. */
    public CaseFacts caseFacts(DuplicateCase item) {
        return caseFacts(item, single);
    }

    /** The same on rows that were read for a list. */
    CaseFacts caseFacts(DuplicateCase item, CaseReads reads) {
        return withAnswers(List.of(sides(item, reads)), CaseOwnerAnswerPolicy::recordOnASide, reads).getFirst();
    }

    /**
     * One case as the question about its two owners reads it (property-create paper-owner spec 4.10): beside
     * {@link #caseFacts(DuplicateCase)} it knows the owner of an open winner, for one read of the winner's lead.
     */
    public CaseFacts answerFacts(DuplicateCase item) {
        return answerFacts(item, single);
    }

    private static CaseFacts answerFacts(DuplicateCase item, CaseReads reads) {
        return withAnswers(List.of(openWinnerKnown(sides(item, reads), reads)), facts -> true, reads).getFirst();
    }

    /** Whether ruling that both sides of an undecided case are one home needs an answer about their owners. */
    public boolean asksWith(DuplicateCase undecided, String proceedingIntakeIdOrNull) {
        return CaseOwnerAnswerPolicy.asks(openWinnerKnown(sides(undecided.ifSameAsset(proceedingIntakeIdOrNull), single), single));
    }

    /** The evidence that tells who the owner of this open side is, should the other side wait for it; none while nobody knows. */
    public Optional<OwnerProof> evidenceIfItGoesOn(Side side) {
        return side.live() && !side.completed() ? evidenceOfOpenSide(side.intakeId(), single) : Optional.empty();
    }

    /** The decided pairs that hold this intake with its selection of now, read the same way. */
    public List<CaseFacts> pairsHolding(InventoryIntake waiting) {
        return pairsHolding(waiting, single);
    }

    /** The same for an answer that only shows it, as {@link #readToShow} reads: not after a lock or a write. */
    List<CaseFacts> pairsHoldingToShow(InventoryIntake waiting) {
        return pairsHolding(waiting, together.of(List.of()));
    }

    private static List<CaseFacts> pairsHolding(InventoryIntake waiting, CaseReads reads) {
        String scope = waiting.scopeHash();
        List<CaseFacts> pairs = reads.casesOf(waiting.getId()).stream()
                .filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET) && CasePolicy.waitingIntake(item).equals(waiting.getId())
                        && CasePolicy.waitingScope(item).equals(scope))
                .map(item -> openWinnerKnown(sides(item, reads), reads)).toList();
        return withAnswers(pairs, facts -> true, reads);
    }

    /** Whether a manager has to say something about the owners of this case now (property-create paper-owner spec 4.10). */
    boolean answerDue(DuplicateCase item, CaseReads reads) {
        return item.decidedAs(CaseOutcome.SAME_ASSET) && !CaseOwnerAnswerPolicy.due(answerFacts(item, reads),
                pairsHolding(reads.row(CasePolicy.waitingIntake(item)), reads)).isEmpty();
    }

    /** The decided pairs in which any of these intakes waits, in whatever selection. They do without an open winner's owner. */
    public List<CaseFacts> pairsWaiting(List<InventoryIntake> ofTheLead) {
        return pairsWaiting(ofTheLead, items -> single);
    }

    /** The same for an answer that only shows it, as {@link #readToShow} reads: not after a lock or a write. */
    List<CaseFacts> pairsWaitingToShow(List<InventoryIntake> ofTheLead) {
        return pairsWaiting(ofTheLead, together::of);
    }

    private List<CaseFacts> pairsWaiting(List<InventoryIntake> ofTheLead, Function<List<DuplicateCase>, CaseReads> readsOf) {
        Set<String> ids = ofTheLead.stream().map(InventoryIntake::getId).collect(Collectors.toSet());
        List<DuplicateCase> holding = cases.findForIntakes(ids).stream().filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET)
                && ids.contains(CasePolicy.waitingIntake(item))).toList();
        CaseReads reads = readsOf.apply(holding);
        return withAnswers(holding.stream().map(item -> sides(item, reads)).toList(), facts -> true, reads);
    }

    private static CaseFacts openWinnerKnown(CaseFacts facts, CaseReads reads) {
        DuplicateCase row = facts.row();
        if (!row.decidedAs(CaseOutcome.SAME_ASSET) || !CasePolicy.openWinnerLive(facts)) {
            return facts;
        }
        return new CaseFacts(row, facts.side(), facts.candidateOrNull(), facts.propertyOwnerOrNull(),
                evidenceOfOpenSide(row.getProceedingIntakeId(), reads).map(OwnerProof::owner).orElse(null),
                facts.waitingProofs(), facts.answers(), facts.canBind());
    }

    /**
     * The evidence in force of an open intake when it tells who the owner is: an account always, a landlord record once evidence
     * of this intake for it was accepted and not cancelled. So a correction that waits for its check changes nothing.
     */
    private static Optional<OwnerProof> evidenceOfOpenSide(String intakeId, CaseReads reads) {
        List<OwnerProof> ofIntake = reads.proofsOfLead(reads.row(intakeId).getLeadId()).stream()
                .filter(proof -> proof.getIntakeId().equals(intakeId)).toList();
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
        InventoryIntake winner = single.row(facts.row().getProceedingIntakeId());
        if (winner.getStatus() == IntakeStatus.COMPLETED) {
            return Optional.of(winner.getProofId());
        }
        return facts.otherOwnerOrNull() == null ? Optional.empty()
                : evidenceOfOpenSide(winner.getId(), single).map(OwnerProof::getId);
    }

    /**
     * What managers said about the two owners, and the proofs they spoke of, for each of these decided pairs that is asked for
     * (property-create paper-owner spec 4.10). A reading asks where an owner is a landlord record, or a home has an owner
     * nobody knows: two accounts cost no statement. It does without the owner of an open winner, because such a pair waits or
     * is over, whoever that owner is.
     */
    private static List<CaseFacts> withAnswers(List<CaseFacts> cases, Predicate<CaseFacts> readByAnswers, CaseReads reads) {
        List<String> asked = cases.stream().filter(facts -> facts.row().decidedAs(CaseOutcome.SAME_ASSET))
                .filter(readByAnswers).map(facts -> facts.row().getId()).toList();
        if (asked.isEmpty()) {
            return List.copyOf(cases);
        }
        Map<String, List<CaseOwnerAnswer>> byCase = reads.answers(asked).stream()
                .collect(Collectors.groupingBy(CaseOwnerAnswer::caseId));
        Map<String, WaitingIntake> waiting = new HashMap<>();
        return cases.stream().map(facts -> {
            DuplicateCase row = facts.row();
            if (!asked.contains(row.getId())) {
                return facts;
            }
            WaitingIntake intake = waiting.computeIfAbsent(CasePolicy.waitingIntake(row),
                    intakeId -> waitingIntake(intakeId, reads));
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

    private static WaitingIntake waitingIntake(String intakeId, CaseReads reads) {
        InventoryIntake row = reads.row(intakeId);
        return new WaitingIntake(row, reads.rowsOfLead(row.getLeadId()), reads.sourceFacts(row),
                reads.proofsOfLead(row.getLeadId()));
    }

    private static CaseFacts sides(DuplicateCase item, CaseReads reads) {
        Side side = side(item.getIntakeId(), item.getScopeHash(), item, reads);
        Side candidate = item.getCandidateIntakeId() == null ? null
                : side(item.getCandidateIntakeId(), item.getCandidateScopeHash(), item, reads);
        String named = item.onProperty() ? item.getCandidatePropertyId() : completedWinnerResult(item, side, candidate);
        OwnerRef owner = named == null ? null : reads.ownerOfHome(named);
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

    private static Side side(String intakeId, String pairScope, DuplicateCase item, CaseReads reads) {
        InventoryIntake row = reads.row(intakeId);
        if (row.getStatus() == IntakeStatus.COMPLETED) {
            return new Side(intakeId, intakeId.equals(item.getProceedingIntakeId()), true, null, row.getResultPropertyId());
        }
        if (!row.getStatus().isOpen() || !pairScope.equals(row.scopeHash())) {
            return new Side(intakeId, false, false, null, null);
        }
        SourceFacts facts = reads.sourceFacts(row);
        OwnerProof proof = reads.proofInForce(row).orElse(null);
        boolean live = proof != null && CurrentRowPolicy.sourceLive(row, facts)
                && proofLive(proof, row, reads.counter(proof.owner()));
        OwnerRef checked = live && proof.accepted() ? proof.owner() : null;
        return new Side(intakeId, live, false, checked, null);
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
        return ruledOut(latestCompleted, rows, cases::findForIntakes);
    }

    /** @param casesOf the cases that name any of these intakes; more of them change nothing */
    static boolean ruledOut(InventoryIntake completed, List<InventoryIntake> rowsOfLead,
                            Function<Set<String>, List<DuplicateCase>> casesOf) {
        Set<String> laterRows = rowsOfLead.stream().filter(row -> row.getIntakeNo() > completed.getIntakeNo())
                .map(InventoryIntake::getId).collect(Collectors.toSet());
        return casesOf.apply(laterRows).stream().anyMatch(item -> laterRows.contains(item.getIntakeId())
                && item.decidedAs(CaseOutcome.DIFFERENT_ASSET)
                && Objects.equals(item.getCandidatePropertyId(), completed.getResultPropertyId()));
    }

}
