package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.CompletedIntakeView;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Use Case Implementation - the latest COMPLETED intake of a lead with its readiness and the ownership of its result
 * property today (E05-S1 spec 5.4). The lead is read with no viewer, as the readiness is: the consumer has already
 * checked that its caller may see the lead. Nothing is written.
 */
@Service
@RequiredArgsConstructor
public class CompletedIntakeService implements CompletedIntakeUseCase {

    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final IntakeReadiness readiness;
    private final InventoryReadRepository inventory;

    @Override
    @Transactional(readOnly = true)
    public Optional<CompletedIntakeView> latest(String leadId) {
        return latest(leadId, evaluator::read, readiness::view);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CompletedIntakeView> latestToShow(String leadId) {
        return latest(leadId, evaluator::readToShow, readiness::viewToShow);
    }

    private Optional<CompletedIntakeView> latest(String leadId, BiFunction<IntakeLead, Instant, IntakeState> stateOf,
                                                 BiFunction<IntakeState, Instant, IntakeBlockView.Readiness> readinessOf) {
        IntakeLead lead = leads.systemFacts(List.of(leadId)).get(leadId);
        if (lead == null) {
            return Optional.empty();
        }
        Instant now = IntakeCommandSupport.now();
        IntakeState state = stateOf.apply(lead, now);
        InventoryIntake row = state.latestCompletedOrNull();
        if (row == null) {
            return Optional.empty();
        }
        String propertyId = row.getResultPropertyId();
        Optional<InventoryReadRepository.PropertyFacts> property = inventory.property(propertyId);
        List<InventoryReadRepository.HoldingFacts> held = inventory.holdingsOn(propertyId, IntakeCommandSupport.today(now));
        List<CompletedIntakeView.OwnershipHolding> holdings = held.stream()
                .map(holding -> new CompletedIntakeView.OwnershipHolding(holding.userId(), holding.relationType(),
                        holding.verificationState(), IntakeOwners.published(holding.owner())))
                .toList();
        return Optional.of(new CompletedIntakeView(row.getId(), propertyId, readinessOf.apply(state, now),
                property.map(InventoryReadRepository.PropertyFacts::ownerId).orElse(null), holdings,
                property.map(found -> IntakeOwners.published(IntakeOwners.ownerOf(found, held))).orElse(null)));
    }
}
