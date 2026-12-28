package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * What a decision and an answer about two owners share (property-create paper-owner spec 4.10): their locks, the stored answer
 * and what it does to the evidence of the waiting intake, that of now and the next one. Every step runs in its caller's transaction.
 */
@Component
@RequiredArgsConstructor
class CaseAnswerSteps {

    private final LockWaitPort lockWaits;
    private final CaseOwnerAnswerDomainRepository answers;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final OwnerPathChecks ownerPaths;
    private final IntakeEvaluator evaluator;
    private final IntakeCommandSupport support;
    private final CaseAnswerChecks checks;
    private final IdGenerator<Long> snowflakeGenerator;

    /** Both leads in id order, then both intakes; the leads as they are under their locks. */
    List<IntakeLead> lockSides(DuplicateCase item, IntakeActor actor) {
        TreeSet<String> intakeIds = new TreeSet<>(Stream.of(item.getIntakeId(), item.getCandidateIntakeId())
                .filter(Objects::nonNull).toList());
        TreeSet<String> leadIds = new TreeSet<>(intakeIds.stream().map(id -> rowOf(id).getLeadId()).toList());
        List<IntakeLead> locked = new ArrayList<>();
        for (String leadId : leadIds) {
            lockWaits.boundWait();
            locked.add(support.lockVisibleLead(leadId, actor));
        }
        for (String intakeId : intakeIds) {
            lockWaits.boundWait();
            intakes.lockById(intakeId);
        }
        return locked;
    }

    /** The undecided cases of every intake of these leads, before a landlord record: the end of the command settles both leads. */
    void lockUndecidedCases(List<IntakeLead> locked) {
        support.lockUndecidedCases(intakes.findByLeadIds(locked.stream().map(IntakeLead::leadId).toList()).stream()
                .map(InventoryIntake::getId).toList());
    }

    /** What the manager says about the owner whom this proof names, with both owners as they are now. */
    CaseOwnerAnswer store(DuplicateCase item, OwnerProof about, OwnerRef other, OwnerAnswer answer, String basis, String userId,
                          Instant now) {
        CaseOwnerAnswer given = CaseOwnerAnswer.of(snowflakeGenerator.generateId(), item.getId(), about.getId(), about.owner(),
                other, answer, basis, userId, now);
        answers.insert(given);
        return given;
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
                            checks.workedEitherSide(inTheWay, actor) ? List.of() : List.of(inTheWay.getId()));
                });
    }

    /**
     * Ends the evidence in force of the waiting intake where the stored answer says so (spec PL-37), with the time of the
     * answer. The row then stands as after a withdrawal. Nobody ran a step of the intake, so no trail is written: the answer
     * is stored with its case.
     *
     * @param correctedOrNull the answer about the same two owners that stood until now
     */
    void endEvidence(DuplicateCase item, CaseOwnerAnswer given, CaseOwnerAnswer correctedOrNull) {
        InventoryIntake waiting = rowOf(CasePolicy.waitingIntake(item));
        if (waiting.getStatus().isOpen() && !waiting.scopeHash().equals(CasePolicy.waitingScope(item))) {
            return;
        }
        proofs.findInForce(waiting.getId()).ifPresent(inForce -> {
            List<CaseFacts> pairs = evaluator.pairsHolding(waiting);
            if (CaseOwnerAnswerPolicy.correctionEnds(given, correctedOrNull, pairs, inForce)
                    || CaseOwnerAnswerPolicy.endsEvidence(pairs, inForce)) {
                support.voidProof(inForce, given.answeredAt());
                support.letGo(waiting, given.answeredAt());
            }
        });
    }

    /**
     * The landlord record that evidence on the current intake belongs to because of "same person", whatever number was typed
     * (spec 4.5 step 1). A lead with a result has the record of that result, if such answers lead there from whoever has the
     * typed number; then the intake itself is bound to nothing (BR-27).
     */
    Optional<LandlordPartyId> boundRecord(IntakeState state, String typedPhoneOrNull) {
        return boundRecord(state, typedPhoneOrNull, evaluator::pairsHolding, evaluator::pairsWaiting);
    }

    private Optional<LandlordPartyId> boundRecord(IntakeState state, String typedPhoneOrNull,
                                                  Function<InventoryIntake, List<CaseFacts>> pairsHolding,
                                                  Function<List<InventoryIntake>, List<CaseFacts>> pairsWaiting) {
        if (state.currentOrNull() == null) {
            return Optional.empty();
        }
        if (state.latestCompletedOrNull() == null) {
            return CaseOwnerAnswerPolicy.binding(pairsHolding.apply(state.currentOrNull()))
                    .map(CaseOwnerAnswer::targetPartyIdOrNull).map(LandlordPartyId::of);
        }
        Optional<LandlordPartyId> holder = Optional.ofNullable(typedPhoneOrNull)
                .flatMap(phone -> parties.findByPhone(phone).or(() -> parties.findByPendingPhone(phone)))
                .map(LandlordParty::getId);
        return holder.isEmpty() ? Optional.empty() : ownerPaths.landlordOfResult(state)
                .filter(result -> CaseOwnerAnswerPolicy.leadsTo(OwnerRef.party(holder.get().getValue()),
                        OwnerRef.party(result.getValue()), pairsWaiting.apply(state.rows())));
    }

    /** An answer binds this evidence as long as evidence with its number would belong to its record now (spec 4.5). */
    boolean binds(IntakeState state, OwnerProof evidence) {
        return binds(state, evidence, this::boundRecord);
    }

    /** The same for an answer that only shows it: the rows behind the cases are read together. Not after a lock or a write. */
    boolean bindsToShow(IntakeState state, OwnerProof evidence) {
        return binds(state, evidence, (shown, typedPhoneOrNull) -> boundRecord(shown, typedPhoneOrNull,
                evaluator::pairsHoldingToShow, evaluator::pairsWaitingToShow));
    }

    private static boolean binds(IntakeState state, OwnerProof evidence,
                                 BiFunction<IntakeState, String, Optional<LandlordPartyId>> boundRecord) {
        return state.currentOrNull() != null && evidence.getIntakeId().equals(state.currentOrNull().getId())
                && boundRecord.apply(state, evidence.evidenceOrNull().typedPhoneOrNull()).map(LandlordPartyId::getValue)
                .filter(evidence.owner().id()::equals).isPresent();
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }
}
