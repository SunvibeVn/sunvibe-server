package vn.sunvibe.property.core.application.service.intake;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;
import vn.sunvibe.property.core.domain.exception.IntakeConflictException;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Use Case Implementation - LandlordPartyCleanupService
 * <p>
 * Four passes, each over ids that it reads a page at a time without a lock: evidence that waits, lead by lead; records that
 * nobody uses; records to forget; evidence that is over. Each lead or row has a transaction of its own, which asks everything
 * again under its lock, so runs may overlap and one row that fails keeps no other from its turn. The look is a transaction that
 * has ended by then: the first read of the lead in the one that writes is its lock.
 * <p>
 * Other jobs wait for the thread of this one, so all of it is bounded: the run in time, a pass in what it changes, and each
 * transaction, the looks too, as a command is.
 */
@Slf4j
@Service
public class LandlordPartyCleanupService implements LandlordPartyCleanupUseCase {

    private static final int PAGE = 200;
    private static final int PASSES = 4;
    /** Before every id. */
    private static final String START = "";

    private final CommandTransaction commands;
    private final TransactionTemplate looks;
    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final LiveProofs liveProofs;
    private final LandlordRecordSteps recordSteps;
    private final IntakeLeadPort leads;
    private final IntakeSourcePort sources;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final Duration kept;
    private final int maxChanged;
    private final Duration maxTime;

    /**
     * @param keepDays   how long a name and a phone stay after their record or evidence has ended
     * @param maxChanged the most leads or rows that one pass changes in one run
     * @param maxTime    how long a run begins with another lead or row; a pass has its share of what the ones before it left
     */
    public LandlordPartyCleanupService(CommandTransaction commands, PlatformTransactionManager transactionManager,
                                       LockWaitPort lockWaits, IntakeCommandSupport support, LiveProofs liveProofs,
                                       LandlordRecordSteps recordSteps, IntakeLeadPort leads, IntakeSourcePort sources,
                                       InventoryIntakeDomainRepository intakes, OwnerProofDomainRepository proofs,
                                       LandlordPartyDomainRepository parties,
                                       @Value("${app.property.intake.landlord-cleanup.keep-days:30}") int keepDays,
                                       @Value("${app.property.intake.landlord-cleanup.max-changed:2000}") int maxChanged,
                                       @Value("${app.property.intake.landlord-cleanup.max-time:30s}") Duration maxTime) {
        if (keepDays < 1) {
            throw new IllegalArgumentException("app.property.intake.landlord-cleanup.keep-days is 1 or more.");
        }
        this.commands = commands;
        this.looks = new TransactionTemplate(transactionManager);
        this.looks.setReadOnly(true);
        this.looks.setTimeout(lockWaits.boundSeconds());
        this.lockWaits = lockWaits;
        this.support = support;
        this.liveProofs = liveProofs;
        this.recordSteps = recordSteps;
        this.leads = leads;
        this.sources = sources;
        this.intakes = intakes;
        this.proofs = proofs;
        this.parties = parties;
        this.kept = Duration.ofDays(keepDays);
        this.maxChanged = maxChanged;
        this.maxTime = maxTime;
    }

    /** What a look found. */
    private record Page(List<String> due, String nextAfterOrNull) {

        /** Every id is due. */
        private static Page of(List<String> ids) {
            return of(ids, ids);
        }

        private static Page of(List<String> due, List<String> lookedAt) {
            return new Page(due, lookedAt.size() < PAGE ? null : lookedAt.getLast());
        }
    }

    /** What one lead or row changed. */
    private record Change(int voided, int discarded, int forgotten, int typedCleared, boolean held) {

        private static final Change NONE = new Change(0, 0, 0, 0, false);
        private static final Change HELD = new Change(0, 0, 0, 0, true);

        private boolean any() {
            return voided + discarded + forgotten + typedCleared > 0;
        }
    }

    /** The sums of a run, and the time it has. */
    private static final class Sums {

        private final long end;
        private int passesLeft = PASSES;
        private long endOfPass;
        private int voided;
        private int discarded;
        private int forgotten;
        private int typedCleared;
        private int skipped;
        private int failed;
        private boolean more;

        private Sums(Duration time) {
            end = System.nanoTime() + time.toNanos();
        }

        private void add(Change change) {
            voided += change.voided();
            discarded += change.discarded();
            forgotten += change.forgotten();
            typedCleared += change.typedCleared();
            skipped += change.held() ? 1 : 0;
        }

        private void beginPass() {
            long now = System.nanoTime();
            endOfPass = now + Math.max(0, end - now) / passesLeft;
            passesLeft--;
        }

        private boolean isPassOver() {
            return System.nanoTime() - endOfPass >= 0;
        }

        private Result result() {
            return new Result(voided, discarded, forgotten, typedCleared, skipped, failed, more);
        }
    }

    @Override
    public Result run() {
        Sums sums = new Sums(maxTime);
        pass("evidence that waits", this::leadsDue, this::endWaiting, sums);
        pass("unused records", each(after -> parties.findUnused(after, PAGE)), this::discard, sums);
        pass("records to forget", each(after -> parties.findToForget(lastEnd(IntakeCommandSupport.now()), after, PAGE)),
                this::forget, sums);
        pass("evidence that is over", each(after -> proofs.findOverWithTyped(lastEnd(IntakeCommandSupport.now()), after, PAGE)),
                this::clearOver, sums);
        return sums.result();
    }

    /** Finds the page after an id. What it goes on without it counts among the failures of its pass. */
    private interface Look {
        Page after(String id, Map<String, Integer> failures);
    }

    /** Each id that this read finds is due. */
    private Look each(Function<String, List<String>> read) {
        return (after, failures) -> Page.of(looked(() -> read.apply(after)));
    }

    private <T> T looked(Supplier<T> read) {
        return looks.execute(status -> {
            lockWaits.begin();
            return read.get();
        });
    }

    /** What ended by then has been kept for long enough. */
    private Instant lastEnd(Instant now) {
        return now.minus(kept);
    }

    /** A pass that cannot look ends, and the next one has its turn. The log names the kinds of failures and no row. */
    private void pass(String name, Look look, Function<String, Change> handle, Sums sums) {
        Map<String, Integer> failures = new TreeMap<>();
        sums.beginPass();
        try {
            goThrough(look, handle, sums, failures);
        } catch (RuntimeException e) {
            count(e, failures);
        }
        if (!failures.isEmpty()) {
            sums.failed += failures.values().stream().mapToInt(Integer::intValue).sum();
            log.warn("LANDLORD_CLEANUP_FAILED pass=\"{}\" failures={}", name, failures);
        }
    }

    private static void count(RuntimeException failure, Map<String, Integer> failures) {
        failures.merge(failure.getClass().getSimpleName(), 1, Integer::sum);
    }

    private void goThrough(Look look, Function<String, Change> handle, Sums sums, Map<String, Integer> failures) {
        int changed = 0;
        String after = START;
        while (after != null) {
            Page page = look.after(after, failures);
            for (String id : page.due()) {
                if (changed >= maxChanged || sums.isPassOver()) {
                    sums.more = true;
                    return;
                }
                Change change = inItsTransaction(id, handle, failures);
                sums.add(change);
                changed += change.any() ? 1 : 0;
            }
            after = page.nextAfterOrNull();
            if (after != null && sums.isPassOver()) {
                sums.more = true;
                return;
            }
        }
    }

    private Change inItsTransaction(String id, Function<String, Change> handle, Map<String, Integer> failures) {
        try {
            return commands.run("clean-up of a landlord's data", () -> handle.apply(id));
        } catch (ChangeInProgressException | IntakeConflictException e) {
            return Change.HELD;
        } catch (RuntimeException e) {
            count(e, failures);
            return Change.NONE;
        }
    }

    // ==================== evidence that waits ====================

    /**
     * A page of which one lead cannot be read is due as a whole: each has a turn of its own, and only that one fails. When the page
     * waited in vain for a lock, each of its leads would too, so the pass ends.
     */
    private Page leadsDue(String after, Map<String, Integer> failures) {
        List<String> page = looked(() -> proofs.findLeadsWithWaitingPaper(after, PAGE));
        try {
            return Page.of(looked(() -> dueAmong(page)), page);
        } catch (RuntimeException e) {
            if (lockWaits.isWaitEnded(e)) {
                throw e;
            }
            count(e, failures);
            return Page.of(page);
        }
    }

    /** Those with something to end or to erase, so nobody waits for a lead on which nothing is due. */
    private List<String> dueAmong(List<String> page) {
        List<OwnerProof> waiting = proofs.findByLeadIds(page).stream().filter(OwnerProof::waitsForCheck).toList();
        Set<String> withoutSource = liveProofs.rowsWithoutSource(
                intakes.findByIds(waiting.stream().map(OwnerProof::getIntakeId).distinct().toList()));
        Set<String> toClear = keptLongEnough(waiting, IntakeCommandSupport.now());
        Set<String> due = waiting.stream()
                .filter(proof -> withoutSource.contains(proof.getIntakeId()) || toClear.contains(proof.getId()))
                .map(proof -> proof.getBinding().leadId()).collect(Collectors.toCollection(TreeSet::new));
        return List.copyOf(due);
    }

    /**
     * Evidence whose row has lost its source is over; evidence that a stop killed stays in force, so its recorder does not learn
     * of the stop from its vanishing, and only what was typed is erased. Commands store evidence that waits as they have read it, so
     * the locks that each of them takes first keep an erased phone from coming back.
     */
    private Change endWaiting(String leadId) {
        IntakeLead lead = leads.lockForShare(leadId)
                .orElseThrow(() -> new IllegalStateException("Evidence names a lead that does not exist."));
        List<InventoryIntake> rows = lockRows(leadId);
        Instant now = IntakeCommandSupport.now();
        SourceFacts source = IntakeEvaluator.sourceFacts(lead, sources.currentSource(leadId, lead.intentCycle()));
        Set<String> records = new TreeSet<>();
        int voided = 0;
        int cleared = 0;
        for (InventoryIntake row : rows) {
            OwnerProof proof = proofs.findInForce(row.getId()).filter(OwnerProof::waitsForCheck).orElse(null);
            if (proof == null) {
                continue;
            }
            if (!CurrentRowPolicy.sourceLive(row, source)) {
                end(proof, row, now);
                records.add(proof.owner().id());
                voided++;
            } else if (cleared(proof, now)) {
                cleared++;
            }
        }
        return new Change(voided, recordSteps.discardUnused(records, null, null, now), 0, cleared, false);
    }

    /** In the order of their ids, as an account does that withdraws: it holds the lead side by side with this. */
    private List<InventoryIntake> lockRows(String leadId) {
        List<InventoryIntake> locked = new ArrayList<>();
        for (String id : intakes.findByLeadId(leadId).stream()
                .filter(row -> row.getStatus().isOpen() || row.getStatus() == IntakeStatus.COMPLETED)
                .map(InventoryIntake::getId).sorted().toList()) {
            lockWaits.boundWait();
            locked.add(intakes.lockById(id).orElseThrow());
        }
        return locked;
    }

    /** An open row is left to the next command of its lead, which abandons it. */
    private void end(OwnerProof proof, InventoryIntake row, Instant now) {
        support.voidProof(proof, now);
        if (row.getStatus() == IntakeStatus.COMPLETED) {
            row.recordChange(now);
            intakes.update(row);
        }
    }

    // ==================== records ====================

    private Change discard(String id) {
        return parties.tryLockById(LandlordPartyId.of(id))
                .map(party -> recordSteps.discardIfUnused(party, null, null, IntakeCommandSupport.now())
                        ? new Change(0, 1, 0, 0, false) : Change.NONE)
                .orElse(Change.HELD);
    }

    private Change forget(String id) {
        return parties.tryLockById(LandlordPartyId.of(id)).map(party -> {
            Instant now = IntakeCommandSupport.now();
            if (!isToForget(party, now)) {
                return Change.NONE;
            }
            recordSteps.forget(party, now);
            return new Change(0, 0, 1, 0, false);
        }).orElse(Change.HELD);
    }

    private boolean isToForget(LandlordParty party, Instant now) {
        return party.getDiscardedAt() != null && party.getForgottenAt() == null
                && !party.getDiscardedAt().isAfter(lastEnd(now));
    }

    // ==================== what was typed ====================

    private Change clearOver(String id) {
        return proofs.tryLockById(id)
                .map(proof -> !proof.inForce() && cleared(proof, IntakeCommandSupport.now()) ? new Change(0, 0, 0, 1, false)
                        : Change.NONE)
                .orElse(Change.HELD);
    }

    private boolean cleared(OwnerProof proof, Instant now) {
        if (keptLongEnough(List.of(proof), now).isEmpty()) {
            return false;
        }
        proof.typedCleared(now);
        proofs.save(proof);
        return true;
    }

    /** The ids of those that still have their typed name and phone and were over by then. */
    private Set<String> keptLongEnough(Collection<OwnerProof> evidence, Instant now) {
        Instant last = lastEnd(now);
        return proofs.findEnds(evidence.stream().filter(OwnerProof::hasTyped).map(OwnerProof::getId).toList()).entrySet().stream()
                .filter(end -> !end.getValue().isAfter(last)).map(Map.Entry::getKey).collect(Collectors.toSet());
    }
}
