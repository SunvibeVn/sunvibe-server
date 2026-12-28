package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.service.intake.CaseOwnerAssembler.CaseOwners;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView;
import vn.sunvibe.property.core.application.usecase.intake.OwnerRequestSnapshot;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.UnitFacts;

import java.util.List;
import java.util.Optional;

/** One case as a manager reads it, after a read, a decision or an answer (property-create intake spec 4.10, 5.4). */
@Component
@RequiredArgsConstructor
class InventoryCaseAssembler {

    private final InventoryIntakeDomainRepository intakes;
    private final InventoryReadRepository inventory;
    private final IntakeLeadPort leads;
    private final IntakeSourcePort sources;
    private final IntakeEvaluator evaluator;
    private final CaseOwnerAssembler owners;
    private final CaseHomeAssembler homes;

    /** The names in it leave rows in the access log, so this needs a transaction that writes. */
    InventoryCaseView view(DuplicateCase item, IntakeActor actor) {
        CaseFacts facts = evaluator.answerFacts(item);
        CaseOwners named = owners.owners(facts, actor);
        InventoryIntake row = rowOf(item.getIntakeId());
        IntakeLead lead = leadOf(row.getId());
        return new InventoryCaseView(item.getId(), item.getStatus().name(), item.getSignal().name(),
                item.getOutcome() == null ? null : item.getOutcome().name(),
                named.mayRead() || facts.answers().isEmpty() ? item.getBasis() : null, item.getDecidedAt(),
                new InventoryCaseView.IntakeSide(row.getId(), lead.leadCode(), lead.wardName(), parts(row)),
                item.onProperty() ? propertyCandidate(item, row, facts) : intakeCandidate(item, facts), named.waitingIntakeIdOrNull(),
                named.sides(), named.answers(), named.answers().stream().anyMatch(InventoryCaseView.OwnerAnswer::due),
                item.getVersion());
    }

    private InventoryCaseView.Candidate propertyCandidate(DuplicateCase item, InventoryIntake asking, CaseFacts facts) {
        PropertyFacts property = inventory.property(item.getCandidatePropertyId())
                .orElseThrow(() -> new IllegalStateException("A case names a property that does not exist."));
        List<UnitFacts> units = inventory.unitsOf(property.id());
        return new InventoryCaseView.Candidate("PROPERTY", null, property.code(),
                new InventoryCaseView.Boundary(property.assetTypeOrNull(), property.layoutOrNull(), property.wardName(),
                        property.street()),
                units.stream().map(unit -> new OwnerRequestSnapshot.Part(unit.code(), unit.locationLabelOrNull())).toList(),
                sameOwner(facts.side().checkedOwnerOrNull(), facts.propertyOwnerOrNull()),
                homes.surveyedPlaces(asking, property.id(), units.stream().map(UnitFacts::id).toList()), homes.earlierRulings(item));
    }

    private InventoryCaseView.Candidate intakeCandidate(DuplicateCase item, CaseFacts facts) {
        InventoryIntake other = rowOf(item.getCandidateIntakeId());
        IntakeLead lead = leadOf(other.getId());
        Optional<IntakeSource> source = sources.currentSource(lead.leadId(), lead.intentCycle());
        return new InventoryCaseView.Candidate("INTAKE", other.getId(), lead.leadCode(),
                new InventoryCaseView.Boundary(other.getAssetType().name(), other.getRentalScope().name(), lead.wardName(),
                        source.map(IntakeSource::addressText).orElse(null)), parts(other),
                sameOwner(facts.side().checkedOwnerOrNull(), facts.candidateOrNull().checkedOwnerOrNull()), List.of(),
                List.of());
    }

    /** Null when one of the two owners is not known. */
    private static Boolean sameOwner(OwnerRef oneOrNull, OwnerRef otherOrNull) {
        return oneOrNull == null || otherOrNull == null ? null : OwnerRef.same(oneOrNull, otherOrNull);
    }

    private static List<OwnerRequestSnapshot.Part> parts(InventoryIntake row) {
        return row.getSelection().stream().map(space -> new OwnerRequestSnapshot.Part(space.code(), space.location())).toList();
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    private IntakeLead leadOf(String intakeId) {
        String leadId = rowOf(intakeId).getLeadId();
        return leads.systemFacts(List.of(leadId)).get(leadId);
    }
}
