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
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Use Case Implementation - staff record that a landlord withdrew the home of a lead, or stopped all of them (property-create
 * paper-owner spec 4.7, BR-30). It asks nobody whether the landlord may be worked with, and looks at no path, gate or limit, so nothing of that kind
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
    private final PropertyOwnershipDomainRepository ownerships;
    private final LeadVisibilityPort visibility;
    private final IntakeLeadPort leads;
    private final UserDirectoryPort users;
    private final IdGenerator<Long> snowflakeGenerator;

    @Override
    public LandlordWithdrawalResult withdraw(String leadId, IntakeActor actor, LandlordWithdrawalCommand command) {
        requireValid(command);
        return command.scope() == WithdrawalScope.LANDLORD
                ? commands.run("landlord stop", () -> stopEveryHome(leadId, actor, command))
                : commands.run("landlord withdrawal", () -> withdrawHome(leadId, actor, command));
    }

    /** What the scope makes necessary or senseless, and a day that nobody could have been told on. */
    private static void requireValid(LandlordWithdrawalCommand command) {
        Map<String, Object> ofLandlord = new LinkedHashMap<>();
        ofLandlord.put("proofId", command.proofIdOrNull());
        ofLandlord.put("landlordVersion", command.landlordVersionOrNull());
        ofLandlord.put("affectedProperties", command.affectedPropertiesOrNull());
        boolean needed = command.scope() == WithdrawalScope.LANDLORD;
        List<String> wrong = new ArrayList<>(ofLandlord.keySet().stream().filter(field -> needed == (ofLandlord.get(field) == null))
                .toList());
        LocalDate toldOn = command.report().toldOn();
        if (toldOn.isBefore(EARLIEST_DAY) || toldOn.isAfter(IntakeCommandSupport.today(IntakeCommandSupport.now()))) {
            wrong.add(TOLD_ON_FIELD);
        }
        if (!wrong.isEmpty()) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, wrong);
        }
    }

    private LandlordWithdrawalResult withdrawHome(String leadId, IntakeActor actor, LandlordWithdrawalCommand command) {
        IntakeState state = lockedState(leadId, actor, command.scope());
        support.requireVersion(state, command.expectedVersionOrNull());
        List<OwnerProof> ofLead = proofs.findByLeadId(leadId);
        List<InventoryIntake> results = results(state);
        // What the caller could read before: only that is told, so a request that was declined answers as one that waits
        boolean workStopped = workRan(state, results, ofLead);
        boolean resultStopped = !liveResults(results, ofLead).isEmpty();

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
     * Only the landlord's record is written: its counter ends the evidence of every lead, so no other lead is locked and nothing
     * on an intake, on evidence or on an account's request changes.
     */
    private LandlordWithdrawalResult stopEveryHome(String leadId, IntakeActor actor, LandlordWithdrawalCommand command) {
        IntakeState state = lockedState(leadId, actor, command.scope());
        OwnerProof evidence = proofs.findOnLead(leadId, command.proofIdOrNull()).filter(OwnerProof::isPaper)
                .filter(OwnerProof::accepted).orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        support.requireVersion(state, command.expectedVersionOrNull());
        LandlordParty party = recordSteps.lock(LandlordPartyId.of(evidence.owner().id())).orElseThrow();
        if (party.getVersion() != command.landlordVersionOrNull()) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
        long homes = ownerships.countHomesOf(party.getId(), IntakeCommandSupport.today(IntakeCommandSupport.now()));
        if (homes != command.affectedPropertiesOrNull()) {
            throw new IntakeRefusedException(IntakeError.AFFECTED_PROPERTIES_CHANGED);
        }
        // Read under the record's lock: a stop that came before this one had ended them already
        List<OwnerProof> ofRecord = proofs.findByLeadId(leadId).stream().filter(proof -> proof.owner().equals(evidence.owner())).toList();
        List<InventoryIntake> results = results(state);
        boolean workStopped = workOf(state, ofRecord).findAny().isPresent();
        List<InventoryIntake> stopping = liveResults(results, ofRecord);
        Instant now = IntakeCommandSupport.now();
        recordSteps.stop(party, command.report(), leadId, actor.userId(), now);
        suspended(leadId, stopping, actor, now);
        return new LandlordWithdrawalResult(workStopped, !stopping.isEmpty(), homes > 0, Math.toIntExact(homes));
    }

    /**
     * The lead and its intakes under their locks. The caller's part in the lead is asked before them, as a scalar, and again
     * once nobody can change it.
     */
    private IntakeState lockedState(String leadId, IntakeActor actor, WithdrawalScope scope) {
        requirePart(visibility.facts(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND)).assignedUserIdOrNull(), actor, scope);
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        requirePart(lead.assigneeOrNull(), actor, scope);
        IntakeState state = support.lockedState(lead, IntakeCommandSupport.now());
        support.requireLandlordEverNamed(state);
        return state;
    }

    /** A manager who sees the lead, and for the home of the lead also its assignee. */
    private void requirePart(String assigneeOrNull, IntakeActor actor, WithdrawalScope scope) {
        if (actor.manager()) {
            return;
        }
        if (scope == WithdrawalScope.LANDLORD) {
            throw new IntakeRefusedException(IntakeError.OWNER_CHECK_NOT_ALLOWED);
        }
        support.requireAssignee(assigneeOrNull, actor);
    }

    private static List<InventoryIntake> results(IntakeState state) {
        return state.rows().stream().filter(row -> row.getStatus() == IntakeStatus.COMPLETED)
                .sorted(Comparator.comparingInt(InventoryIntake::getIntakeNo)).toList();
    }

    private static Predicate<InventoryIntake> namesProof(OwnerProof proof) {
        return row -> proof.getId().equals(row.getProofId());
    }

    /** The results that rest on one of these proofs, as long as it is good. */
    private List<InventoryIntake> liveResults(List<InventoryIntake> results, List<OwnerProof> among) {
        return results.stream().filter(row -> among.stream().filter(proof -> namesProof(proof).test(row))
                .anyMatch(proof -> evaluator.proofLive(proof, row))).toList();
    }

    /**
     * The block showed work: an intake past its draft, a request that reads as waiting, or evidence on a result that the result
     * was not completed or restored with. Evidence that waits reads the same when a stop has ended it, so it counts here.
     */
    private boolean workRan(IntakeState state, List<InventoryIntake> results, List<OwnerProof> ofLead) {
        InventoryIntake current = state.currentOrNull();
        boolean openRow = current != null && current.getStatus().isOpen() && state.effectiveOrNull() != IntakeStatus.DRAFT;
        return openRow || IntakeBlockAssembler.requestReadsWaiting(state, IntakeCommandSupport.now())
                || workOf(state, ofLead).findAny().isPresent()
                || results.stream().anyMatch(row -> ofLead.stream().filter(OwnerProof::waitsForCheck)
                .anyMatch(proof -> proof.getIntakeId().equals(row.getId())));
    }

    /**
     * Good evidence that no result rests on: on the open intake of now, or newer than what a result was completed or restored
     * with. An open row that the lead no longer goes by, as after it was closed, is no work that anybody could read.
     */
    private Stream<OwnerProof> workOf(IntakeState state, List<OwnerProof> among) {
        InventoryIntake current = state.currentOrNull();
        return state.rows().stream().filter(row -> row.getStatus() == IntakeStatus.COMPLETED
                        || row.getStatus().isOpen() && current != null && row.getId().equals(current.getId()))
                .flatMap(row -> among.stream().filter(proof -> proof.getIntakeId().equals(row.getId()) && !namesProof(proof).test(row)
                        && evaluator.proofLive(proof, row)));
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
        suspended(leadId, results.stream().filter(row -> firstTime.stream()
                .anyMatch(proof -> proof.getIntakeId().equals(row.getId()))).toList(), actor, now);
        firstTime.stream().filter(proof -> !proof.isPaper()).map(OwnerProof::getUserId).distinct()
                .forEach(userId -> users.notifyOwner(userId, OwnerNotice.OWNER_WITHDRAWAL_RECORDED));
    }

    /** One entry of the lead, about the latest of these results; none when nothing stopped. */
    private void suspended(String leadId, List<InventoryIntake> stopping, IntakeActor actor, Instant now) {
        if (!stopping.isEmpty()) {
            InventoryIntake row = stopping.getLast();
            leads.recordActivity(leadId, new IntakeHistoryEntry(IntakeHistoryEntry.Type.INVENTORY_INTAKE_SUSPENDED, actor.userId(),
                    row.getId(), row.getIntakeNo(), now));
        }
    }
}
