package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * When a landlord last said stop, for a home, for a lead and for the landlord, and what that leaves of evidence on paper
 * (property-create paper-owner spec 4.1, 4.4, 4.7): a call made before a stop, or at its very moment, says nothing any more.
 * It runs in its caller's transaction; a command asks after the lock of the landlord record.
 */
@Component
@RequiredArgsConstructor
class LandlordStopChecks {

    /** The latest result of a lead on one home, as readiness reads it: completed last, then the higher id. */
    private static final Comparator<InventoryIntake> LATEST = Comparator.comparing(InventoryIntake::getCompletedAt)
            .thenComparing(InventoryIntake::getId);

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final OwnerWithdrawalDomainRepository withdrawals;
    private final LandlordPartyDomainRepository parties;

    /** Empty when nobody stopped this home. */
    Optional<Instant> stopTimeOf(String propertyId) {
        return stopTimeOf(intakes.findCompletedByResult(propertyId));
    }

    /** When a landlord last withdrew on this lead: as staff recorded it, or as an account did that had confirmed here. */
    Optional<Instant> leadStopTime(String leadId) {
        return latest(withdrawals.latestRecordedAt(leadId), proofs.latestAccountWithdrawal(leadId));
    }

    /**
     * What a call or a meeting has to come after to accept evidence of this landlord on this lead: the last stop of the lead's
     * home, of the lead and of everything the landlord has. Empty when nothing ever stopped.
     */
    Optional<Instant> earliestAfter(IntakeState state, String partyId) {
        return latest(homeOf(state).flatMap(this::stopTimeOf), leadStopTime(state.lead().leadId()),
                parties.lastStopAt(LandlordPartyId.of(partyId)));
    }

    /** The same for this evidence: what a manager typed over accepted evidence is checked by a call that came after that. */
    Optional<Instant> earliestAfter(IntakeState state, OwnerProof evidence) {
        LandlordPartyId party = LandlordPartyId.of(evidence.owner().id());
        return latest(earliestAfter(state, party.getValue()), parties.correctionOf(party, evidence.getId()));
    }

    /** The same for a check of the contact itself, which also has to come after the last change of it (spec 4.4, 4.6). */
    Optional<Instant> earliestAfterForRecheck(IntakeState state, LandlordPartyId party) {
        return latest(earliestAfter(state, party.getValue()), parties.lastContactChangeAt(party));
    }

    /**
     * The homes that go on once the contact of this locked record was checked (spec 4.6): some lead's latest result there names
     * evidence of the record that stands, as {@link #standing} says of one lead. Read together, so that more homes take no more
     * statements.
     */
    Set<String> standingHomesOf(LandlordParty party) {
        Map<String, OwnerProof> inForce = proofs.findByPartyId(party.getId().getValue()).stream()
                .filter(proof -> proof.accepted() && proof.inForce())
                .collect(Collectors.toMap(OwnerProof::getId, Function.identity()));
        Set<String> leadIds = inForce.values().stream().map(proof -> proof.getBinding().leadId()).collect(Collectors.toSet());
        List<InventoryIntake> results = intakes.findByLeadIds(leadIds).stream()
                .collect(Collectors.groupingBy(InventoryIntake::getLeadId)).values().stream()
                .map(CurrentRowPolicy::latestCompleted).flatMap(Optional::stream)
                .filter(row -> inForce.containsKey(row.getProofId())
                        && IntakeEvaluator.proofLive(inForce.get(row.getProofId()), row, party.getStops())).toList();
        Map<String, List<InventoryIntake>> onHomes = intakes.findCompletedByResults(results.stream()
                        .map(InventoryIntake::getResultPropertyId).collect(Collectors.toSet())).stream()
                .collect(Collectors.groupingBy(InventoryIntake::getResultPropertyId));
        List<OwnerProof> named = proofs.findByIds(onHomes.values().stream().flatMap(List::stream).map(InventoryIntake::getProofId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<String, Instant> byStaff = withdrawals.latestRecordedAt(leadIds);
        Map<String, Instant> byAccount = proofs.latestAccountWithdrawals(leadIds);
        return results.stream().filter(row -> latest(latestStop(onHomes.get(row.getResultPropertyId()), named),
                        Optional.ofNullable(byStaff.get(row.getLeadId())), Optional.ofNullable(byAccount.get(row.getLeadId())))
                        .map(inForce.get(row.getProofId()).getConfirmedAt()::isAfter).orElse(true))
                .map(InventoryIntake::getResultPropertyId).collect(Collectors.toSet());
    }

    /**
     * Accepted, live, and by a call that came after the last stop of the lead's home and of the lead: a completion and a
     * restoration may use it.
     */
    boolean standing(IntakeState state, OwnerProof proof) {
        return calledAfterTheHomeStopped(state, proof) && calledAfterTheLeadStopped(proof);
    }

    /** The lead's result goes on with this evidence, and nobody has withdrawn on the lead since its call. */
    boolean keptOnResult(IntakeState state, OwnerProof proof) {
        return namedAndGoingOn(state, proof) && calledAfterTheLeadStopped(proof);
    }

    private boolean calledAfterTheHomeStopped(IntakeState state, OwnerProof proof) {
        return acceptedAndLive(state, proof)
                && homeOf(state).flatMap(this::stopTimeOf).map(proof.getConfirmedAt()::isAfter).orElse(true);
    }

    /** For accepted evidence the time of confirmation is that of the call or the meeting. */
    boolean calledAfterTheLeadStopped(OwnerProof accepted) {
        return leadStopTime(accepted.getBinding().leadId()).map(accepted.getConfirmedAt()::isAfter).orElse(true);
    }

    /**
     * Accepted and live evidence that the lead's result names, while no stop of another lead holds the home: one that came later
     * than the call is over by a later check of the landlord, as readiness reads it.
     */
    private boolean namedAndGoingOn(IntakeState state, OwnerProof proof) {
        InventoryIntake row = state.currentOrNull();
        if (!acceptedAndLive(state, proof) || row.getStatus() != IntakeStatus.COMPLETED || !proof.getId().equals(row.getProofId())) {
            return false;
        }
        List<InventoryIntake> completed = intakes.findCompletedByResult(row.getResultPropertyId());
        Instant stop = stopTimeOf(completed.stream().filter(result -> !result.getLeadId().equals(row.getLeadId())).toList())
                .orElse(null);
        if (stop == null || proof.getConfirmedAt().isAfter(stop)) {
            return true;
        }
        Instant laterCheck = UnitStopPolicy.laterCheckAt(proof.owner(), proof.counter(), proofs.findAcceptedByLeadIds(
                completed.stream().map(InventoryIntake::getLeadId).distinct().toList()));
        return laterCheck != null && laterCheck.isAfter(stop);
    }

    /**
     * The assignee has nothing to record while this holds. Evidence that keeps its intake waiting behind a side that is gone does
     * not: only a new check lets the intake go on (property-create PL-47).
     */
    boolean held(IntakeState state, OwnerProof proof) {
        return state.cases().stream().noneMatch(CaseOwnerAnswerPolicy::waitsForNewCheck)
                && (standing(state, proof) || keptOnResult(state, proof));
    }

    /**
     * What the state of the evidence tells the assignee. An account that withdrew on this lead after the call does not show in
     * it, so this never asks the lead's own stop time (property-create paper-owner spec, PL-31).
     */
    boolean heldAsShown(IntakeState state, OwnerProof proof) {
        return calledAfterTheHomeStopped(state, proof) || namedAndGoingOn(state, proof);
    }

    /**
     * Accepted evidence with a stamp that nobody of the staff put there: they recorded no withdrawal on the lead since the
     * evidence was. So an account did that had confirmed the lead before, and what an assignee reads must not tell (spec 5.3,
     * PL-31, PL-48). Once staff recorded a withdrawal too, before the account or after it, the evidence is withdrawn like any.
     */
    boolean stoppedByAccountOnly(OwnerProof proof) {
        if (!proof.isPaper() || !proof.accepted() || proof.getWithdrawnAt() == null) {
            return false;
        }
        Instant recordedAt = proof.evidenceOrNull().recordedAt();
        return withdrawals.latestRecordedAt(proof.getBinding().leadId()).filter(byStaff -> byStaff.isAfter(recordedAt)).isEmpty();
    }

    /** Live evidence was recorded after the landlord's last stop of everything, so its counter is the record's. */
    private static boolean acceptedAndLive(IntakeState state, OwnerProof proof) {
        return state.proofLive() && proof.getId().equals(state.proofOrNull().getId()) && proof.isPaper() && proof.accepted();
    }

    /** The home of the lead's latest result, else the one that its current row links to. */
    private static Optional<String> homeOf(IntakeState state) {
        if (state.latestCompletedOrNull() != null) {
            return Optional.of(state.latestCompletedOrNull().getResultPropertyId());
        }
        return Optional.ofNullable(state.currentOrNull()).map(InventoryIntake::getTarget)
                .filter(target -> target.mode() == TargetMode.LINK).map(IntakeTarget::propertyIdOrNull);
    }

    @SafeVarargs
    private static Optional<Instant> latest(Optional<Instant>... stops) {
        return Stream.of(stops).flatMap(Optional::stream).max(Comparator.naturalOrder());
    }

    private Optional<Instant> stopTimeOf(List<InventoryIntake> completedOnHome) {
        return latestStop(completedOnHome, proofs.findByIds(completedOnHome.stream().map(InventoryIntake::getProofId)
                .filter(Objects::nonNull).toList()));
    }

    /**
     * The latest withdrawal or correction among the proofs that each lead's latest result on the home names.
     *
     * @param completedOnHome the completed rows whose result is the home
     * @param named           the proofs these rows name, in any order
     */
    static Optional<Instant> latestStop(List<InventoryIntake> completedOnHome, List<OwnerProof> named) {
        Map<String, OwnerProof> byId = named.stream().collect(Collectors.toMap(OwnerProof::getId, Function.identity()));
        return latestOfEachLead(completedOnHome).stream().map(InventoryIntake::getProofId).filter(Objects::nonNull).map(byId::get)
                .filter(Objects::nonNull).map(OwnerProof::stoppedAtOrNull).filter(Objects::nonNull)
                .max(Comparator.naturalOrder());
    }

    /** The latest result of each lead among these rows of one home. */
    static Collection<InventoryIntake> latestOfEachLead(List<InventoryIntake> completedOnHome) {
        return completedOnHome.stream()
                .collect(Collectors.toMap(InventoryIntake::getLeadId, Function.identity(), BinaryOperator.maxBy(LATEST))).values();
    }
}
