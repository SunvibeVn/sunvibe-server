package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.LandlordWithdrawalCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeHistoryEntry;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityPort;
import vn.sunvibe.property.core.application.shared.external.user.OwnerNotice;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalResult;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalUseCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Use Case Implementation - staff record that a landlord withdrew the home of a lead (property-create paper-owner spec 4.7,
 * BR-30). It asks nobody whether the landlord may be worked with, and looks at no path, gate or limit, so nothing of that kind
 * keeps the landlord's word from being stored. The locks are taken in the order lead, intakes, evidence, undecided cases,
 * landlord records; the time of the command is taken after the last one, so whatever came before it ended earlier.
 */
@Service
@RequiredArgsConstructor
public class LandlordWithdrawalService implements LandlordWithdrawalUseCase {

    private static final String TOLD_ON_FIELD = "toldOn";
    /** A technical bound: ISO dates reach years that the database cannot store. */
    private static final LocalDate EARLIEST_DAY = LocalDate.of(1900, 1, 1);

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final IntakeEvaluator evaluator;
    private final LandlordRecordSteps recordSteps;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final OwnerWithdrawalDomainRepository withdrawals;
    private final LeadVisibilityPort visibility;
    private final IntakeLeadPort leads;
    private final UserDirectoryPort users;
    private final IdGenerator<Long> snowflakeGenerator;

    @Override
    public LandlordWithdrawalResult withdraw(String leadId, IntakeActor actor, LandlordWithdrawalCommand command) {
        if (command.scope() != WithdrawalScope.PROPERTY) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of("scope"));
        }
        LocalDate toldOn = command.report().toldOn();
        if (toldOn.isBefore(EARLIEST_DAY) || toldOn.isAfter(IntakeCommandSupport.today(IntakeCommandSupport.now()))) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of(TOLD_ON_FIELD));
        }
        return commands.run("landlord withdrawal", () -> withdrawHome(leadId, actor, command));
    }

    private LandlordWithdrawalResult withdrawHome(String leadId, IntakeActor actor, LandlordWithdrawalCommand command) {
        IntakeState state = lockedState(leadId, actor);
        support.requireVersion(state, command.expectedVersionOrNull());
        List<OwnerProof> ofLead = proofs.findByLeadId(leadId);
        List<InventoryIntake> results = results(state);
        // What the caller could read before: only that is told, so a request that was declined answers as one that waits
        boolean workStopped = workRan(state, results, ofLead);
        boolean resultStopped = results.stream().anyMatch(row -> named(row, ofLead).filter(proof -> evaluator.proofLive(proof, row))
                .isPresent());

        List<OwnerProof> ending = ofLead.stream()
                .filter(proof -> proof.inForce() || results.stream().anyMatch(namesProof(proof)))
                .sorted(Comparator.comparing(OwnerProof::getId)).toList();
        Set<String> records = locked(state, ending);
        // After the last lock, so what another command stored before this one ended earlier than the withdrawal
        Instant now = IntakeCommandSupport.now();
        List<OwnerProof> firstTime = stamp(ending, now);
        endWork(state, ending, now);
        record(state, command.report(), actor, now);
        tell(leadId, results, firstTime, actor, now);
        recordSteps.discardUnused(records, leadId, actor.userId(), now);
        return new LandlordWithdrawalResult(workStopped, resultStopped, !results.isEmpty(), results.isEmpty() ? 0 : 1);
    }

    /**
     * The lead and its intakes under their locks. The caller's part in the lead is asked before them, as a scalar, and again
     * once nobody can change it.
     */
    private IntakeState lockedState(String leadId, IntakeActor actor) {
        requirePart(visibility.facts(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND)).assignedUserIdOrNull(), actor);
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        requirePart(lead.assigneeOrNull(), actor);
        IntakeState state = support.lockedState(lead, IntakeCommandSupport.now());
        // Nobody was ever named as the landlord of such a lead, so there is nobody whose word this could be
        if (!proofs.anyPaperOnLead(leadId) && !support.anyOwnerRequest(state)) {
            throw new IntakeRefusedException(IntakeError.NOTHING_TO_WITHDRAW);
        }
        return state;
    }

    /** The assignee, or a manager who sees the lead. */
    private void requirePart(String assigneeOrNull, IntakeActor actor) {
        if (!actor.manager()) {
            support.requireAssignee(assigneeOrNull, actor);
        }
    }

    private static List<InventoryIntake> results(IntakeState state) {
        return state.rows().stream().filter(row -> row.getStatus() == IntakeStatus.COMPLETED)
                .sorted(Comparator.comparingInt(InventoryIntake::getIntakeNo)).toList();
    }

    private static Predicate<InventoryIntake> namesProof(OwnerProof proof) {
        return row -> proof.getId().equals(row.getProofId());
    }

    private static Optional<OwnerProof> named(InventoryIntake result, List<OwnerProof> ofLead) {
        return ofLead.stream().filter(proof -> namesProof(proof).test(result)).findFirst();
    }

    /**
     * The block showed work: an intake past its draft, a request that reads as waiting, or evidence on a result that the result
     * was not completed or restored with, be it waiting or good to restore with.
     */
    private boolean workRan(IntakeState state, List<InventoryIntake> results, List<OwnerProof> ofLead) {
        InventoryIntake current = state.currentOrNull();
        boolean openRow = current != null && current.getStatus().isOpen() && state.effectiveOrNull() != IntakeStatus.DRAFT;
        return openRow || IntakeBlockAssembler.requestReadsWaiting(state, IntakeCommandSupport.now())
                || results.stream().anyMatch(row -> ofLead.stream().filter(OwnerProof::inForce)
                .filter(proof -> proof.getIntakeId().equals(row.getId()) && !namesProof(proof).test(row))
                .anyMatch(proof -> proof.waitsForCheck() || evaluator.proofLive(proof, row)));
    }

    /** The evidence that ends, the undecided cases, then the landlord records it names, whose ids are answered. */
    private Set<String> locked(IntakeState state, List<OwnerProof> ending) {
        for (OwnerProof proof : ending) {
            lockWaits.boundWait();
            proofs.lockById(proof.getId());
        }
        support.lockUndecidedCases(state.rowIds());
        Set<String> records = ending.stream().filter(OwnerProof::isPaper).map(proof -> proof.owner().id())
                .collect(Collectors.toSet());
        recordSteps.lockAll(records);
        return records;
    }

    /** @return those that were not withdrawn before */
    private List<OwnerProof> stamp(List<OwnerProof> ending, Instant now) {
        List<OwnerProof> held = proofs.findByIds(ending.stream().map(OwnerProof::getId).toList());
        List<OwnerProof> firstTime = held.stream().filter(proof -> proof.getWithdrawnAt() == null).toList();
        for (OwnerProof proof : held) {
            proof.withdraw(now);
            proofs.save(proof);
            support.clearRequestSnapshot(proof);
        }
        return firstTime;
    }

    /** Whatever else ran on the lead. A row is not settled: one whose survey was taken back waits for the next command. */
    private void endWork(IntakeState state, List<OwnerProof> ending, Instant now) {
        Set<String> stampedRows = ending.stream().map(OwnerProof::getIntakeId).collect(Collectors.toSet());
        for (InventoryIntake row : state.rows()) {
            boolean open = row.getStatus().isOpen();
            if (!open && row.getStatus() != IntakeStatus.COMPLETED) {
                continue;
            }
            support.voidOpenRequests(row.getId(), now);
            support.closeUndecidedCases(row.getId());
            if (open && row.getStatus() != IntakeStatus.DRAFT) {
                row.backToDraft(now);
                intakes.update(row);
            } else if (!open && stampedRows.contains(row.getId())) {
                row.recordChange(now);
                intakes.update(row);
            }
        }
    }

    /** On the intake of now; a lead that has none any more keeps it on its latest one. */
    private void record(IntakeState state, WithdrawalReport report, IntakeActor actor, Instant now) {
        InventoryIntake row = Optional.ofNullable(state.currentOrNull()).orElseGet(() -> state.rows().stream()
                .max(Comparator.comparingInt(InventoryIntake::getIntakeNo)).orElseThrow());
        withdrawals.insert(new OwnerWithdrawal(snowflakeGenerator.generateId(), row.getId(), row.getLeadId(), report,
                actor.userId(), now));
    }

    /**
     * Once for each ending: the History of the lead when evidence of a result ended, and the account whose confirmation did. An
     * account hears that staff recorded it, never that it withdrew by itself.
     */
    private void tell(String leadId, List<InventoryIntake> results, List<OwnerProof> firstTime, IntakeActor actor, Instant now) {
        results.stream().filter(row -> firstTime.stream().anyMatch(proof -> proof.getIntakeId().equals(row.getId())))
                .reduce((earlier, later) -> later).ifPresent(row -> leads.recordActivity(leadId, new IntakeHistoryEntry(
                        IntakeHistoryEntry.Type.INVENTORY_INTAKE_SUSPENDED, actor.userId(), row.getId(), row.getIntakeNo(), now)));
        firstTime.stream().filter(proof -> !proof.isPaper()).map(OwnerProof::getUserId).distinct()
                .forEach(userId -> users.notifyOwner(userId, OwnerNotice.OWNER_WITHDRAWAL_RECORDED));
    }
}
