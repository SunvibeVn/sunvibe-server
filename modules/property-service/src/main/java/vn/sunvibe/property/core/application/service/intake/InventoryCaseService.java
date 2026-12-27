package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseUseCase;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Use Case Implementation - cases (property-create intake spec 4.10, 5.4, S-22). A decision locks both leads, then both intakes,
 * in id order, and then the row of the case. Who owns what is read each time, never stored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InventoryCaseService implements InventoryCaseUseCase {

    private static final int MAX_SIZE = 50;
    private static final int MAX_PAGE = 10_000;
    private static final String CASE_READ = "CASE_READ";
    /** A status of the list and of no case: the decided cases that wait for an answer about their owners. */
    private static final String ANSWER_DUE = "ANSWER_DUE";
    private static final int ANSWER_DUE_LIMIT = 500;
    /** From so many cases on, the log says how many a list read. */
    private static final int LOGGED_FROM = 1000;
    /** The most ids of cases that one line of the log names. */
    private static final int LOGGED_IDS = 20;
    private static final String BASIS_FIELD = "basis";
    private static final String OWNER_ANSWER_FIELD = "ownerAnswer";

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final DuplicateCaseDomainRepository cases;
    private final InventoryIntakeDomainRepository intakes;
    private final IntakeEvaluator evaluator;
    private final IntakeCommandSupport support;
    private final OwnerProofDomainRepository proofs;
    private final CaseAnswerChecks answerChecks;
    private final CaseAnswerSteps answerSteps;
    private final InventoryCaseAssembler views;
    private final CaseAnswerDueAssembler answersDue;
    private final IntakeTrailDomainRepository trail;
    private final CaseListReads listReads;

    @Override
    @Transactional(readOnly = true)
    public CasePage list(IntakeActor actor, String statusOrNull, int page, int size) {
        boolean answerDue = ANSWER_DUE.equals(statusOrNull);
        CaseStatus status = answerDue ? CaseStatus.DECIDED : listStatus(statusOrNull);
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_SIZE) {
            throw refused("size");
        }
        List<DuplicateCase> listed = answerDue ? answersDue.due(ANSWER_DUE_LIMIT) : cases.findByStatus(status);
        if (listed.size() >= LOGGED_FROM) {
            log.info("CASE_LIST_SIZE status={} cases={}", status, listed.size());
        }
        Map<String, Boolean> workedByLead = new HashMap<>();
        List<String> leftOut = new ArrayList<>();
        List<DuplicateCase> visible = listReads.keep(listed, (item, reads) -> {
            if (status == CaseStatus.OPEN && CasePolicy.read(evaluator.caseFacts(item, reads)) != Reading.OPEN) {
                return false;
            }
            if (!answerChecks.sidesKnown(item, reads)) {
                leftOut.add(item.getId());
                return false;
            }
            return !answerChecks.workedEitherSide(item, actor, reads, workedByLead);
        });
        if (!leftOut.isEmpty()) {
            log.warn("CASE_SIDE_MISSING cases={} first={}", leftOut.size(),
                    leftOut.subList(0, Math.min(LOGGED_IDS, leftOut.size())));
        }
        int from = Math.min(page * size, visible.size());
        int to = Math.min(from + size, visible.size());
        List<DuplicateCase> ofPage = visible.subList(from, to);
        CaseReads reads = listReads.of(ofPage);
        List<CaseItem> items = ofPage.stream().map(item -> {
            IntakeLead lead = reads.lead(reads.row(item.getIntakeId()).getLeadId());
            return new CaseItem(item.getId(), lead.leadCode(), lead.wardName(), item.getCreatedAt(),
                    answerDue || evaluator.answerDue(item, reads));
        }).toList();
        return new CasePage(items, page, size, visible.size());
    }

    private static CaseStatus listStatus(String statusOrNull) {
        if (statusOrNull == null || CaseStatus.OPEN.name().equals(statusOrNull)) {
            return CaseStatus.OPEN;
        }
        if (CaseStatus.DECIDED.name().equals(statusOrNull)) {
            return CaseStatus.DECIDED;
        }
        throw refused("status");
    }

    /** Not read-only: opening a case writes an access log row (property-create intake spec 4.12). */
    @Override
    @Transactional
    public InventoryCaseView read(String caseId, IntakeActor actor) {
        DuplicateCase item = found(caseId);
        answerChecks.requireNotWorked(item, actor, false);
        trail.recordAccess(actor.userId(), rowOf(item.getIntakeId()).getLeadId(), item.getIntakeId(), caseId, CASE_READ,
                IntakeCommandSupport.now());
        return views.view(item, actor);
    }

    @Override
    public InventoryCaseView decide(String caseId, IntakeActor actor, String outcome, String proceedingIntakeIdOrNull,
                                    String basis, String ownerAnswerOrNull, Long expectedVersion) {
        // The basis is stored with an answer too, and there it is a note about a landlord
        String text = ownerAnswerOrNull == null ? IntakeText.require(BASIS_FIELD, basis, IntakeText.MAX_REASON)
                : LandlordText.basis(basis);
        Ruling ruling = new Ruling(outcome(outcome), proceedingIntakeIdOrNull, text, answer(ownerAnswerOrNull), expectedVersion);
        return answerChecks.loggingDenials(actor,
                () -> commands.run("case decision", () -> decideLocked(caseId, actor, ruling)));
    }

    /** What a manager sent, its values read. */
    private record Ruling(CaseOutcome outcome, String proceedingOrNull, String basis, OwnerAnswer answerOrNull,
                          Long expectedVersion) {

        /** The basis can be about the landlords. */
        @Override
        public String toString() {
            return "Ruling[" + outcome + ", " + proceedingOrNull + ", " + expectedVersion + "]";
        }
    }

    private InventoryCaseView decideLocked(String caseId, IntakeActor actor, Ruling ruling) {
        DuplicateCase scalar = found(caseId);
        // The leads load under their locks first: a read before them would stay in the persistence context, and the decision
        // would run on what the lead was before the command it waited for
        List<IntakeLead> locked = answerSteps.lockSides(scalar, actor);
        answerChecks.requireNotWorked(scalar, actor, ruling.answerOrNull() != null);
        lockWaits.boundWait();
        DuplicateCase item = cases.lockById(caseId).orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        // After the last wait: evidence that ended while this command waited was not in force at the ruling
        Instant now = IntakeCommandSupport.now();
        if (ruling.expectedVersion() == null || ruling.expectedVersion() != item.getVersion()) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
        if (CasePolicy.read(evaluator.caseFacts(item)) != Reading.OPEN) {
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        requireProceeding(item, ruling.outcome(), ruling.proceedingOrNull());

        item.decide(ruling.outcome(), ruling.proceedingOrNull(), ruling.basis(), actor.userId(), now);
        // Only a decided case has a side that waits, and with it a question; nothing is stored before it is answered
        Optional<CaseFacts> sameAsset = item.decidedAs(CaseOutcome.SAME_ASSET) ? Optional.of(evaluator.answerFacts(item))
                : Optional.empty();
        Optional<CaseFacts> question = sameAsset.filter(CaseOwnerAnswerPolicy::asks);
        requireAnswer(item, actor, question.orElse(null), ruling.answerOrNull(), locked);
        cases.update(item);
        CaseOwnerAnswer given = question.map(facts -> answerSteps.store(item,
                proofs.findInForce(CasePolicy.waitingIntake(item)).orElseThrow(), facts.otherOwnerOrNull(),
                ruling.answerOrNull(), ruling.basis(), actor.userId(), now)).orElse(null);
        if (sameAsset.map(CasePolicy::presentOwner).filter(OwnerRef::isParty).isPresent()) {
            answerSteps.requireOneHome(item, actor);
        } else {
            requireOneForcedProperty(item);
        }
        if (given != null) {
            answerSteps.endEvidence(item, given, null);
        }
        if (ruling.outcome() == CaseOutcome.DIFFERENT_ASSET && item.getSignal() == CaseSignal.LINK_PLACE) {
            clearTarget(item.getIntakeId(), now);
        }
        locked.forEach(lead -> support.settle(evaluator.read(lead, now), now));
        return views.view(item, actor);
    }

    /**
     * property-create paper-owner spec 4.10, 7.4: an answer belongs to a question. Where one stands, only somebody independent
     * of both sides rules on the case. That, and who the two owners are, is read again once the landlord records cannot change
     * any more: an answer is about the owners of the question.
     *
     * @param questionOrNull the decided case, when it asks about its two owners
     * @param locked         the leads of both sides
     */
    private void requireAnswer(DuplicateCase item, IntakeActor actor, CaseFacts questionOrNull, OwnerAnswer answerOrNull,
                               List<IntakeLead> locked) {
        if (questionOrNull == null) {
            if (answerOrNull != null) {
                throw refused(OWNER_ANSWER_FIELD);
            }
            return;
        }
        answerChecks.requireIndependent(item, actor);
        if (answerOrNull == null) {
            throw new IntakeRefusedException(IntakeError.OWNER_ANSWER_REQUIRED, List.of(OWNER_ANSWER_FIELD));
        }
        answerSteps.lockUndecidedCases(locked);
        answerChecks.lockRecords(item);
        answerChecks.requireIndependent(item, actor);
        CaseFacts again = evaluator.answerFacts(item);
        if (!Objects.equals(CasePolicy.presentOwner(again), CasePolicy.presentOwner(questionOrNull))
                || !Objects.equals(again.otherOwnerOrNull(), questionOrNull.otherOwnerOrNull())) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
    }

    private static OwnerAnswer answer(String answerOrNull) {
        if (answerOrNull == null) {
            return null;
        }
        return Stream.of(OwnerAnswer.values()).filter(value -> value.name().equals(answerOrNull)).findFirst()
                .orElseThrow(() -> refused(OWNER_ANSWER_FIELD));
    }

    private static CaseOutcome outcome(String outcome) {
        if (CaseOutcome.SAME_ASSET.name().equals(outcome)) {
            return CaseOutcome.SAME_ASSET;
        }
        if (CaseOutcome.DIFFERENT_ASSET.name().equals(outcome)) {
            return CaseOutcome.DIFFERENT_ASSET;
        }
        throw refused("outcome");
    }

    /** property-create intake spec 5.4: required only for SAME_ASSET on an intake candidate, and then one of the two sides. */
    private static void requireProceeding(DuplicateCase item, CaseOutcome decision, String proceedingOrNull) {
        boolean needed = decision == CaseOutcome.SAME_ASSET && !item.onProperty();
        boolean oneOfTheSides = item.getIntakeId().equals(proceedingOrNull) || Objects.equals(item.getCandidateIntakeId(),
                proceedingOrNull);
        if (needed ? !oneOfTheSides : proceedingOrNull != null) {
            throw refused("proceedingIntakeId");
        }
    }

    /** property-create intake spec 4.10: a second same-user SAME_ASSET on another property would merge two assets, which is out of scope. */
    private void requireOneForcedProperty(DuplicateCase decided) {
        InventoryIntake row = rowOf(CasePolicy.waitingIntake(decided));
        if (decided.getOutcome() != CaseOutcome.SAME_ASSET) {
            return;
        }
        List<CaseFacts> forcing = evaluator.caseFacts(row).stream().filter(facts -> CasePolicy.read(facts) == Reading.FORCED)
                .filter(facts -> CasePolicy.waitingIntake(facts.row()).equals(row.getId())).toList();
        if (forcing.stream().map(CasePolicy::namedProperty).distinct().count() > 1) {
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
    }

    private void clearTarget(String intakeId, Instant now) {
        InventoryIntake row = rowOf(intakeId);
        row.clearTarget(now);
        intakes.update(row);
    }

    private DuplicateCase found(String caseId) {
        return cases.findById(caseId).orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    private static IntakeRefusedException refused(String field) {
        return new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of(field));
    }
}
