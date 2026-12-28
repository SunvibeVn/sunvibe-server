package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.CaseAnswerDeniedException;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.SurveyedPlacePolicy;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Who may rule on a case and say something about its two owners (property-create intake spec 4.3, paper-owner spec 5.2, 9.2).
 * But for {@link #loggingDenials}, every check runs in its caller's transaction.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CaseAnswerChecks {

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final LandlordLockPort locks;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final SingleCaseReads single;
    private final LandlordCheckerChecks checkers;
    private final LandlordAttemptChecks attempts;

    /**
     * An intake on one side of a case. The survey is the one that this intake stands on, also when a manager took it back or another
     * one of the lead replaced it.
     */
    private record SideIntake(String leadId, String revisionId) {

        private static SideIntake of(InventoryIntake row) {
            return new SideIntake(row.getLeadId(), row.getSourceChecklistId());
        }
    }

    /** property-create intake spec 4.3 and 4.10, SP-8: either side's lead or survey, those of every link of a home included. */
    boolean workedEitherSide(DuplicateCase item, IntakeActor actor) {
        return workedEitherSide(item, actor, single, new HashMap<>());
    }

    /**
     * Whether both sides of the case are there, and somebody can say who made each survey that they or their leads stand on. A home
     * that has no row any more is none.
     */
    boolean sidesKnown(DuplicateCase item, CaseReads reads) {
        if (item.onProperty() && reads.home(item.getCandidatePropertyId()).isEmpty()) {
            return false;
        }
        InventoryIntake asking = reads.row(item.getIntakeId());
        List<SideIntake> sides = Stream.concat(Stream.of(SideIntake.of(asking)), otherSide(item, asking, reads).stream()).toList();
        return sides.stream().allMatch(side -> reads.visitorsOf(side.revisionId()).isPresent())
                && sides.stream().allMatch(side -> reads.work(reads.lead(side.leadId())).isPresent());
    }

    /**
     * Fails when it depends on a home that has no row any more: a list asks {@link #sidesKnown} first. A survey of which nobody can say
     * who made it keeps everybody out.
     *
     * @param workedByLead what was found out about the leads so far, for a list; not about surveys, because the intakes of one lead
     *                     can stand on several
     */
    boolean workedEitherSide(DuplicateCase item, IntakeActor actor, CaseReads reads, Map<String, Boolean> workedByLead) {
        Predicate<SideIntake> worked = side -> workedByLead.computeIfAbsent(side.leadId(),
                leadId -> reads.work(reads.lead(leadId)).map(work -> OwnerCheckerPolicy.hasWorked(actor.userId(), work)).orElse(true))
                || reads.visitorsOf(side.revisionId()).map(visit -> actor.userId().equals(visit.performedBy())
                || actor.userId().equals(visit.recordedBy())).orElse(true);
        InventoryIntake asking = reads.row(item.getIntakeId());
        return worked.test(SideIntake.of(asking)) || otherSide(item, asking, reads).stream().anyMatch(worked);
    }

    /** The other intake; of a home the one that it came from, if any, and its links. */
    private static List<SideIntake> otherSide(DuplicateCase item, InventoryIntake asking, CaseReads reads) {
        if (!item.onProperty()) {
            return List.of(SideIntake.of(reads.row(item.getCandidateIntakeId())));
        }
        PropertyFacts home = reads.home(item.getCandidatePropertyId())
                .orElseThrow(() -> new IllegalStateException("A case names a home that does not exist."));
        return Stream.concat(Stream.ofNullable(home.intakeIdOrNull()).map(reads::row).map(SideIntake::of),
                SurveyedPlacePolicy.links(asking, reads.linksOfHome(home.id())).stream()
                        .map(link -> new SideIntake(link.leadId(), link.sourceChecklistId()))).toList();
    }

    /** @param answering the caller sent an answer about the two owners, so a refusal is an attempt on somebody's evidence */
    void requireNotWorked(DuplicateCase item, IntakeActor actor, boolean answering) {
        if (workedEitherSide(item, actor)) {
            throw answering ? denied(item, actor) : new IntakeRefusedException(IntakeError.CASE_NOT_ALLOWED);
        }
    }

    /** Nobody answers about evidence that they had a part in, on either side; a leader answers about none. */
    void requireIndependent(DuplicateCase item, IntakeActor actor) {
        if (!checkers.independentForAnswer(actor, item)) {
            throw denied(item, actor);
        }
    }

    /**
     * Keeps the landlord records that {@link #requireIndependent} reads now as they are until the end of the transaction, in id
     * order. A check that ends on another lead can exclude who typed a contact, so whoever may answer is asked again after it,
     * also about a record that came to a side in the meantime.
     */
    void lockRecords(DuplicateCase item) {
        for (String record : new TreeSet<>(checkers.recordsForAnswer(item))) {
            lockWaits.boundWait();
            locks.withinRecordWait(() -> parties.lockForShare(LandlordPartyId.of(record)));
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

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }
}
