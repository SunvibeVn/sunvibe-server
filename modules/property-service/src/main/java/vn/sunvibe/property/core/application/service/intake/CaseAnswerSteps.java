package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.CaseAnswerDeniedException;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * What a decision and an answer about two owners share (property-create paper-owner spec 4.10, 5.2). But for
 * {@link #loggingDenials}, every step runs in its caller's transaction, under the locks of both leads, both intakes and the
 * case.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CaseAnswerSteps {

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final LandlordLockPort locks;
    private final CaseOwnerAnswerDomainRepository answers;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final InventoryReadRepository inventory;
    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final IntakeWork work;
    private final LandlordCheckerChecks checkers;
    private final LandlordAttemptChecks attempts;
    private final IdGenerator<Long> snowflakeGenerator;

    // ==================== who may answer ====================

    /** property-create intake spec 4.3: either side's lead, a property candidate's origin intake included. */
    boolean workedEitherSide(DuplicateCase item, IntakeActor actor, Map<String, Boolean> workedByLead) {
        Stream<String> origin = item.onProperty() ? inventory.property(item.getCandidatePropertyId())
                .map(PropertyFacts::intakeIdOrNull).stream() : Stream.empty();
        Stream<String> sides = Stream.of(item.getIntakeId(), item.getCandidateIntakeId()).filter(Objects::nonNull);
        return Stream.concat(sides, origin).map(this::leadOf).anyMatch(lead -> workedByLead
                .computeIfAbsent(lead.leadId(), id -> work.hasWorked(actor.userId(), lead)));
    }

    /** @param answering the caller sent an answer about the two owners, so a refusal is an attempt on somebody's evidence */
    void requireNotWorked(DuplicateCase item, IntakeActor actor, boolean answering) {
        if (workedEitherSide(item, actor, new HashMap<>())) {
            throw answering ? denied(item, actor) : new IntakeRefusedException(IntakeError.CASE_NOT_ALLOWED);
        }
    }

    /** Nobody answers about evidence that they had a part in, on either side (spec 5.2); a leader answers about none. */
    void requireIndependent(DuplicateCase item, IntakeActor actor) {
        if (!checkers.independentForAnswer(actor, item)) {
            throw denied(item, actor);
        }
    }

    /** The row names the intake that waits; while nobody has ruled, that is the one the case was opened for. */
    private IntakeRefusedException denied(DuplicateCase item, IntakeActor actor) {
        if (!actor.checkerRole()) {
            return new IntakeRefusedException(IntakeError.CASE_NOT_ALLOWED);
        }
        InventoryIntake waiting = rowOf(CasePolicy.waitingIntake(item));
        String record = proofs.findInForce(waiting.getId()).or(() -> proofs.latestPaperOnRow(waiting.getId()))
                .map(OwnerProof::owner).filter(OwnerRef::isParty).map(OwnerRef::id).orElse(null);
        return new CaseAnswerDeniedException(waiting.getLeadId(), waiting.getId(), record);
    }

    /**
     * Runs a command outside any transaction. A denial goes out whatever becomes of its row, which is stored once the command
     * is rolled back: one line says so when it could not be, without an id.
     */
    <T> T loggingDenials(IntakeActor actor, Supplier<T> command) {
        try {
            return command.get();
        } catch (CaseAnswerDeniedException denial) {
            try {
                commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                    attempts.logDenial(actor.userId(), denial.leadId(), denial.intakeId(), denial.partyIdOrNull(),
                            IntakeCommandSupport.now());
                    return null;
                });
            } catch (RuntimeException e) {
                log.warn("The access log row {} was not stored: {}", LandlordAttemptChecks.CHECK_DENIED,
                        e.getClass().getSimpleName());
            }
            throw denial;
        }
    }

    // ==================== the answer ====================

    /**
     * Keeps every landlord record that {@link #requireIndependent} reads as it is until the end of the transaction, in id
     * order. A check that ends on another lead can exclude who typed a contact, so whoever may answer is asked again after it.
     */
    void lockRecords(DuplicateCase item) {
        for (String record : new TreeSet<>(checkers.recordsOfSides(item))) {
            lockWaits.boundWait();
            locks.withinRecordWait(() -> parties.lockForShare(LandlordPartyId.of(record)));
        }
    }

    /** What the manager says about the owner whom this proof names, with both owners as they are now. */
    void store(DuplicateCase item, OwnerProof waitingProof, OwnerRef other, OwnerAnswer answer, String basis, String userId,
               Instant now) {
        answers.insert(CaseOwnerAnswer.of(snowflakeGenerator.generateId(), item.getId(), waitingProof.getId(),
                waitingProof.owner(), other, answer, basis, userId, now));
    }

    /**
     * An intake is tied to one home (spec PL-35): a decision that names another one than an earlier case does is refused, and
     * the refusal names that case to a caller who may read it. Asked once the answer is stored, for it can be what names the
     * home, and before it ends any evidence.
     */
    void requireOneHome(DuplicateCase item, IntakeActor actor) {
        List<CaseFacts> pairs = evaluator.pairsHolding(rowOf(CasePolicy.waitingIntake(item)));
        pairs.stream().filter(facts -> facts.row().getId().equals(item.getId())).findFirst()
                .flatMap(decided -> CaseOwnerAnswerPolicy.tiedToAnotherHome(decided, pairs)).map(CaseFacts::row)
                .ifPresent(inTheWay -> {
                    throw new IntakeRefusedException(IntakeError.INTAKE_STATE,
                            workedEitherSide(inTheWay, actor, new HashMap<>()) ? List.of() : List.of(inTheWay.getId()));
                });
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    private IntakeLead leadOf(String intakeId) {
        String leadId = rowOf(intakeId).getLeadId();
        return leads.systemFacts(List.of(leadId)).get(leadId);
    }
}
