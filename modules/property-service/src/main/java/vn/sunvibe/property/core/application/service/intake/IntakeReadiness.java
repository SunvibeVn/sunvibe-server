package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.domain.model.intake.AvailabilityItem;
import vn.sunvibe.property.core.domain.model.intake.IntakeSuspension;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.intake.UnitMapping;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.ownership.OwnerStanding;
import vn.sunvibe.property.core.domain.policy.intake.ReadinessPolicy;
import vn.sunvibe.property.core.domain.policy.intake.ReadinessReason;
import vn.sunvibe.property.core.domain.policy.intake.ReadinessState;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy;
import vn.sunvibe.property.core.domain.repository.IntakeSuspensionDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeUnitMappingDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * The readiness of the lead's latest COMPLETED row, computed on every read (property-create intake spec 4.11, property-create BR-19). Nothing
 * here is stored, so a mark, a hold or a lost sign-in shows at once.
 * <p>
 * The units also carry the stops of brokerage-agreement BR-3 that come from another lead with a result on the same
 * property or from the property itself (BR-18, SV-215), as the groups PROPERTY_STOP and UNIT_STOP, which name no lead.
 * They are read from the rows that record them, never from another lead's computed state: another lead's hold or closure
 * neither starts nor ends one, and an owner's withdrawal ends when the property's owner confirms again on a completed
 * result of the property, or, on the home of a landlord record, with a later check.
 * <p>
 * One rule, two loaders (E05-S6b, S6b-D6): the instance methods read one lead's rows, in a fixed order, and hand them to the
 * package-private static methods, which turn loaded rows into the readiness; the set read of units loads the same tables
 * for many leads at once and calls the same static methods. {@link #viewToShow} is between the two: one lead's rows, and those
 * behind the cases of its home as that set read loads them ({@link DisputeReads}).
 */
@Component
@RequiredArgsConstructor
public class IntakeReadiness {

    private static final String AVAILABILITY_DIFFERS = "AVAILABILITY_DIFFERS";

    private final OwnerProofDomainRepository proofs;
    private final InventoryReadRepository inventory;
    private final IntakeUnitMappingDomainRepository mappings;
    private final IntakeSourcePort sources;
    private final IntakeSuspensionDomainRepository suspensions;
    private final InventoryIntakeDomainRepository intakes;
    private final IntakeDisputes disputes;
    private final IntakeOwners owners;
    private final DisputeReads disputeReads;

    /** For a command, and for whoever may run inside one: the rows behind each case that names the home are read one by one. */
    public IntakeBlockView.Readiness view(IntakeState state, Instant now) {
        return view(state, now, this::oneByOne);
    }

    /**
     * The same for an answer that only shows it: those rows are read together, so that more cases take no more statements.
     * Not after a lock or a write of the same transaction.
     */
    public IntakeBlockView.Readiness viewToShow(IntakeState state, Instant now) {
        return view(state, now, this::together);
    }

    private IntakeBlockView.Readiness view(IntakeState state, Instant now, CaseStopsRead read) {
        InventoryIntake row = state.latestCompletedOrNull();
        if (row == null) {
            return new IntakeBlockView.Readiness(ReadinessState.NONE.name(), List.of(), null, List.of(),
                    ReadinessPolicy.MISSING_FOR_BROKERAGE);
        }
        OwnerRef owner = ownerOf(row);
        OwnerStanding standing = owners.standing(owner);
        ReadinessPolicy.Result result = ReadinessPolicy.of(facts(state, row, owner, standing));
        List<UnitMapping> mapped = mappings.findByIntakeId(row.getId());
        UnitStopPolicy.Facts stops = stops(state, row, mapped, owner, standing, now, read);
        return readiness(result, row, units(state, row, mapped, stops));
    }

    public ReadinessPolicy.Result result(IntakeState state) {
        InventoryIntake row = state.latestCompletedOrNull();
        if (row == null) {
            return new ReadinessPolicy.Result(ReadinessState.NONE, List.of());
        }
        OwnerRef owner = ownerOf(row);
        return ReadinessPolicy.of(facts(state, row, owner, owners.standing(owner)));
    }

    private OwnerRef ownerOf(InventoryIntake row) {
        return owners.ownerOf(inventory.property(row.getResultPropertyId()).orElse(null));
    }

    private ReadinessPolicy.Facts facts(IntakeState state, InventoryIntake row, OwnerRef ownerOrNull,
                                        OwnerStanding standing) {
        boolean stands = proofStands(proofOf(row), ownerOrNull, owners::counter);
        return readinessFacts(state.lead(), state.source().map(IntakeSource::revisionId).orElse(null),
                state.source().map(IntakeSource::reasonOrNull).orElse(null), state.marks(), state.suspensions(), row, stands,
                standing);
    }

    /**
     * brokerage-agreement BR-3, BR-18 (SV-215): the facts the stops of the property and of this result's units are read
     * from. Every COMPLETED result on the property counts, of any lead and whatever that lead's status; the other leads'
     * marks and suspensions are read from their rows, and no other lead's readiness is computed. Each such lead costs the
     * read of its marks and of its suspensions, and each result on the property one read of the proof it names. The home of a
     * landlord record also costs one read of the accepted proofs of those leads, for its later check.
     */
    private UnitStopPolicy.Facts stops(IntakeState state, InventoryIntake row, List<UnitMapping> mapped, OwnerRef owner,
                                       OwnerStanding standing, Instant now, CaseStopsRead read) {
        String propertyId = row.getResultPropertyId();
        String self = state.lead().leadId();
        List<InventoryIntake> onProperty = intakes.findCompletedByResult(propertyId);
        Map<String, Set<String>> unitsByIntake = unitsByIntake(mappings.findByUnitIds(mapped.stream()
                .map(UnitMapping::unitId).toList()));
        Map<String, OwnerProof> proofByRow = new HashMap<>();
        onProperty.forEach(result -> proofByRow.put(result.getId(), proofOf(result)));
        Map<String, List<IntakeSource.MarkedRevision>> marksByLead = new HashMap<>();
        Map<String, List<IntakeSuspension>> suspensionsByLead = new HashMap<>();
        for (String leadId : otherLeadIds(onProperty, self)) {
            marksByLead.put(leadId, sources.markedRevisions(leadId));
            suspensionsByLead.put(leadId, suspensions.findByLeadId(leadId));
        }
        boolean holdsAlone = ownerHoldsAlone(owner,
                () -> inventory.currentOwners(propertyId, IntakeCommandSupport.today(now)));
        CaseStops ofCases = read.of(propertyId, onProperty, owner, self);
        Instant laterCheckAt = laterCheckAt(owner, standing, onProperty, proofs::findAcceptedByLeadIds);
        return stopFacts(self, owner, standing, onProperty, unitsByIntake, proofByRow, marksByLead, suspensionsByLead,
                holdsAlone, ofCases.ownerDisputed(), ofCases.resultRuledOut(), laterCheckAt);
    }

    /** What the cases say of a home: {@link IntakeDisputes#ownerDisputed} and {@link IntakeDisputes#resultRuledOut}. */
    private record CaseStops(boolean ownerDisputed, boolean resultRuledOut) {
    }

    /** One of the two ways to read it. */
    @FunctionalInterface
    private interface CaseStopsRead {

        /** @param onProperty every COMPLETED row on the home, of any lead */
        CaseStops of(String propertyId, List<InventoryIntake> onProperty, OwnerRef ownerOrNull, String selfLeadId);
    }

    private CaseStops oneByOne(String propertyId, List<InventoryIntake> onProperty, OwnerRef ownerOrNull, String selfLeadId) {
        return new CaseStops(disputes.ownerDisputed(propertyId, ownerOrNull), disputes.resultRuledOut(propertyId, selfLeadId));
    }

    private CaseStops together(String propertyId, List<InventoryIntake> onProperty, OwnerRef ownerOrNull, String selfLeadId) {
        Map<String, OwnerRef> owner = ownerOrNull == null ? Map.of() : Map.of(propertyId, ownerOrNull);
        DisputeReads.Rows rows = disputeReads.of(Map.of(propertyId, onProperty), owner);
        return new CaseStops(rows.ownerDisputed(propertyId, ownerOrNull),
                rows.resultRuledOut(propertyId, onProperty, selfLeadId));
    }

    private OwnerProof proofOf(InventoryIntake row) {
        return row.getProofId() == null ? null : proofs.findById(row.getProofId()).orElse(null);
    }

    private List<IntakeBlockView.ReadinessUnit> units(IntakeState state, InventoryIntake row, List<UnitMapping> mapped,
                                                      UnitStopPolicy.Facts stops) {
        Map<String, InventoryReadRepository.UnitFacts> units = inventory.units(mapped.stream().map(UnitMapping::unitId).toList())
                .stream().collect(Collectors.toMap(InventoryReadRepository.UnitFacts::id, Function.identity()));
        return readinessUnits(row, mapped, units, state.suspensions(), stops);
    }

    // ==================== the rule, fed by loaded rows (S6b-D6) ====================

    /**
     * The facts of the lead-level state of a result (property-create intake spec 4.11): the lead's status, a mark on the
     * result's source, a moved intent cycle, the lost or held evidence of the current source when the result stands on it,
     * the proof, the owner's standing and a whole-lead suspension.
     *
     * @param currentRevisionIdOrNull the revision of the lead's current source; null when it has none
     * @param currentReasonOrNull     why that source is not usable; null when it is or when there is none
     * @param proofStands             {@link #proofStands} of the proof the result names
     */
    static ReadinessPolicy.Facts readinessFacts(IntakeLead lead, String currentRevisionIdOrNull, String currentReasonOrNull,
                                                List<IntakeSource.MarkedRevision> marks,
                                                List<IntakeSuspension> leadSuspensions, InventoryIntake row,
                                                boolean proofStands, OwnerStanding ownerStanding) {
        Set<String> marked = marks.stream().map(IntakeSource.MarkedRevision::revisionId).collect(Collectors.toSet());
        boolean onCurrentSource = row.getSourceChecklistId().equals(currentRevisionIdOrNull);
        String reason = onCurrentSource ? currentReasonOrNull : null;
        return new ReadinessPolicy.Facts(lead.status(), marked.contains(row.getSourceChecklistId()),
                row.getIntentCycle() != lead.intentCycle(), "EVIDENCE_GONE".equals(reason),
                "EVIDENCE_HELD".equals(reason), proofStands,
                ownerStanding.eligible(), IntakeEvaluator.wholeLeadRestricted(leadSuspensions), ownerStanding.recheckDue());
    }

    /**
     * Spec 4.11: withdrawn, voided or made before the account's last loss of sign-in reads as not confirmed. Evidence on
     * paper, and any proof on a landlord record's home, also has to be accepted, not corrected, and to name the home's owner
     * (property-create paper-owner spec 4.7, 4.9). The counter is asked for a proof that can stand only.
     *
     * @param counterOf the counter of an owner now; negative when it is not known
     */
    static boolean proofStands(OwnerProof proofOrNull, OwnerRef homeOwnerOrNull, ToIntFunction<OwnerRef> counterOf) {
        if (proofOrNull == null || !proofOrNull.inForce()) {
            return false;
        }
        boolean recordInvolved = proofOrNull.isPaper() || homeOwnerOrNull != null && homeOwnerOrNull.isParty();
        if (recordInvolved && !(proofOrNull.accepted() && proofOrNull.stoppedAtOrNull() == null
                && OwnerRef.same(proofOrNull.owner(), homeOwnerOrNull))) {
            return false;
        }
        return proofOrNull.sameCounter(counterOf.applyAsInt(proofOrNull.owner()));
    }

    /** The other leads with a COMPLETED result on the property, each once, sorted. */
    static List<String> otherLeadIds(List<InventoryIntake> onProperty, String selfLeadId) {
        return onProperty.stream().map(InventoryIntake::getLeadId).filter(leadId -> !leadId.equals(selfLeadId))
                .distinct().sorted().toList();
    }

    /** The units each intake maps, among the mappings given. */
    static Map<String, Set<String>> unitsByIntake(List<UnitMapping> mappings) {
        return mappings.stream().collect(Collectors.groupingBy(UnitMapping::intakeId,
                Collectors.mapping(UnitMapping::unitId, Collectors.toSet())));
    }

    /**
     * brokerage-agreement BR-3 (e): the OWNER rows valid today name the property's owner and nobody else. They are read
     * only when the property has an owner.
     */
    static boolean ownerHoldsAlone(OwnerRef ownerOrNull, Supplier<List<OwnerRef>> currentOwners) {
        return ownerOrNull != null && currentOwners.get().equals(List.of(ownerOrNull));
    }

    /**
     * property-create paper-owner spec 4.7: the later check of a landlord record's home, among the proofs of every lead with a
     * COMPLETED result on this home, this lead included. Null, and nothing asked, for the home of anybody else.
     */
    static Instant laterCheckAt(OwnerRef ownerOrNull, OwnerStanding standing, List<InventoryIntake> onProperty,
                                Function<List<String>, List<OwnerProof>> proofsOfLeads) {
        if (ownerOrNull == null || !ownerOrNull.isParty()) {
            return null;
        }
        return UnitStopPolicy.laterCheckAt(ownerOrNull, standing.counter(), proofsOfLeads.apply(
                onProperty.stream().map(InventoryIntake::getLeadId).distinct().sorted().toList()));
    }

    /**
     * brokerage-agreement BR-3, BR-18 (SV-215): the facts of the stops from the loaded rows of the property: its COMPLETED
     * results, the units they map, the proof each names (or null), and each other lead's marks and suspensions.
     *
     * @param laterCheckAtOrNull {@link UnitStopPolicy#laterCheckAt} of a landlord record's home
     */
    static UnitStopPolicy.Facts stopFacts(String selfLeadId, OwnerRef ownerOrNull, OwnerStanding standing,
                                          List<InventoryIntake> onProperty, Map<String, Set<String>> unitsByIntake,
                                          Map<String, OwnerProof> proofByRow,
                                          Map<String, List<IntakeSource.MarkedRevision>> marksByLead,
                                          Map<String, List<IntakeSuspension>> suspensionsByLead, boolean ownerHoldsAlone,
                                          boolean ownerDisputed, boolean resultRuledOut, Instant laterCheckAtOrNull) {
        List<UnitStopPolicy.Completion> completions = new ArrayList<>();
        onProperty.stream().filter(result -> result.getLeadId().equals(selfLeadId)).forEach(result -> completions.add(
                new UnitStopPolicy.Completion(false, unitsByIntake.getOrDefault(result.getId(), Set.of()),
                        result.getCompletedAt(), false, null,
                        UnitStopPolicy.ownerConfirmedAt(proofByRow.get(result.getId()), ownerOrNull))));
        List<UnitStopPolicy.OtherLead> otherLeads = new ArrayList<>();
        for (String leadId : otherLeadIds(onProperty, selfLeadId)) {
            List<IntakeSource.MarkedRevision> marks = marksByLead.getOrDefault(leadId, List.of());
            List<IntakeSuspension> ofLead = suspensionsByLead.getOrDefault(leadId, List.of());
            List<InventoryIntake> results = onProperty.stream().filter(result -> result.getLeadId().equals(leadId)).toList();
            InventoryIntake latest = results.stream().max(Comparator.comparing(InventoryIntake::getCompletedAt)
                    .thenComparing(InventoryIntake::getId)).orElseThrow();
            OwnerProof latestProof = proofByRow.get(latest.getId());
            otherLeads.add(new UnitStopPolicy.OtherLead(IntakeEvaluator.wholeLeadRestricted(ofLead),
                    latestProof == null ? null : latestProof.stoppedAtOrNull(), suspendedUnits(ofLead)));
            for (InventoryIntake result : results) {
                Optional<IntakeSource.MarkedRevision> mark = marks.stream()
                        .filter(item -> item.revisionId().equals(result.getSourceChecklistId())).findFirst();
                completions.add(new UnitStopPolicy.Completion(true, unitsByIntake.getOrDefault(result.getId(), Set.of()),
                        result.getCompletedAt(), mark.map(item -> IntakeEvaluator.reconciliationKind(item.kind())).orElse(false),
                        mark.map(IntakeSource.MarkedRevision::markedAt).orElse(null),
                        UnitStopPolicy.ownerConfirmedAt(proofByRow.get(result.getId()), ownerOrNull)));
            }
        }
        return new UnitStopPolicy.Facts(standing.usable(), ownerHoldsAlone, ownerDisputed, resultRuledOut, otherLeads,
                completions, laterCheckAtOrNull);
    }

    /**
     * The units of a result with their reasons: this lead's own unit suspension, then a difference of availability on a
     * link, then the stops of brokerage-agreement BR-3 from another lead or the property.
     *
     * @param mapped    the mappings of the result whose units are answered
     * @param unitsById the stored units, by id; a unit missing here has no code and no availability difference
     */
    static List<IntakeBlockView.ReadinessUnit> readinessUnits(InventoryIntake row, List<UnitMapping> mapped,
                                                              Map<String, InventoryReadRepository.UnitFacts> unitsById,
                                                              List<IntakeSuspension> leadSuspensions,
                                                              UnitStopPolicy.Facts stops) {
        Set<String> restricted = suspendedUnits(leadSuspensions);
        boolean link = row.getTarget() != null && row.getTarget().mode() == TargetMode.LINK;
        List<IntakeBlockView.ReadinessUnit> views = new ArrayList<>();
        for (UnitMapping mapping : mapped) {
            InventoryReadRepository.UnitFacts unit = unitsById.get(mapping.unitId());
            List<String> reasons = new ArrayList<>();
            if (restricted.contains(mapping.unitId())) {
                reasons.add(ReadinessReason.RESTRICTED.name());
            }
            if (link && unit != null && differs(row, mapping, unit)) {
                reasons.add(AVAILABILITY_DIFFERS);
            }
            // brokerage-agreement BR-3, BR-18: the stops of another lead or of the property, after this lead's own reasons
            UnitStopPolicy.stops(mapping.unitId(), stops).forEach(stop -> reasons.add(stop.name()));
            views.add(new IntakeBlockView.ReadinessUnit(mapping.unitId(), unit == null ? null : unit.code(), reasons.isEmpty(),
                    List.copyOf(reasons)));
        }
        return List.copyOf(views);
    }

    /** The readiness of a result as the block and the published read show it. */
    static IntakeBlockView.Readiness readiness(ReadinessPolicy.Result result, InventoryIntake row,
                                               List<IntakeBlockView.ReadinessUnit> units) {
        return new IntakeBlockView.Readiness(result.state().name(), result.reasons().stream().map(ReadinessReason::name).toList(),
                row.getSourceChecklistId(), units, ReadinessPolicy.MISSING_FOR_BROKERAGE);
    }

    private static Set<String> suspendedUnits(List<IntakeSuspension> ofLead) {
        return ofLead.stream().filter(IntakeSuspension::isActive).map(IntakeSuspension::getUnitIdOrNull)
                .filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /** property-create intake spec 4.9: on a link nothing is written to the unit; a difference shows here. */
    private static boolean differs(InventoryIntake row, UnitMapping mapping, InventoryReadRepository.UnitFacts unit) {
        return row.getAvailability().stream().filter(item -> item.spaceId().equals(mapping.spaceId())).findFirst()
                .map(AvailabilityItem::state).map(state -> !state.unitState().name().equals(unit.availabilityState()))
                .orElse(false);
    }
}
