package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.agreement.UnitAgreementPort;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.policy.party.LandlordReturnPolicy;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.UnitFacts;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The stopped homes a landlord is asked about when evidence of them is accepted again (property-create paper-owner spec 4.4).
 * It runs in its caller's transaction; an acceptance asks after the lock of the landlord record.
 */
@Component
@RequiredArgsConstructor
class LandlordReturnChecks {

    /** A technical bound on what one read lists. */
    private static final int MAX_HOMES = 250;

    private final InventoryReadRepository inventory;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final UnitAgreementPort agreements;

    /**
     * @param ownHomeIdOrNull the home of the lead's result, when it is stopped
     * @param homeIdByCode    for a lead without a result: the stopped homes of the record, by code
     */
    record StoppedHomes(String ownHomeIdOrNull, Map<String, String> homeIdByCode) {

        boolean ownHome() {
            return ownHomeIdOrNull != null;
        }

        List<String> codes() {
            return List.copyOf(homeIdByCode.keySet());
        }

        /** The home that a body with this code speaks of; null when it speaks of none that is stopped. */
        String meantOrNull(String codeOrNull) {
            return ownHome() || codeOrNull == null ? ownHomeIdOrNull : homeIdByCode.get(codeOrNull);
        }
    }

    StoppedHomes of(IntakeState state, LandlordParty party) {
        InventoryIntake result = state.latestCompletedOrNull();
        if (result != null) {
            return new StoppedHomes(ownHomeStopped(result, party) ? result.getResultPropertyId() : null, Map.of());
        }
        List<PropertyFacts> homes = inventory.homesWithEndedProof(party.getId().getValue(), party.getStops(), MAX_HOMES);
        List<InventoryIntake> completed = intakes.findCompletedByResults(homes.stream().map(PropertyFacts::id).toList());
        Map<String, List<InventoryIntake>> byHome = completed.stream()
                .collect(Collectors.groupingBy(InventoryIntake::getResultPropertyId));
        Facts facts = facts(completed);
        Map<String, String> stopped = new LinkedHashMap<>();
        homes.stream().filter(home -> stopped(byHome.getOrDefault(home.id(), List.of()), facts, party))
                .forEach(home -> stopped.put(home.code(), home.id()));
        return new StoppedHomes(null, stopped);
    }

    /** A unit of this home has an unfinished agreement, or nobody could say; the caller then refuses and writes nothing. */
    boolean agreementOpen(String propertyId) {
        return agreements.anyUnfinished(inventory.unitsOf(propertyId).stream().map(UnitFacts::id).collect(Collectors.toSet()));
    }

    /** Asked about the lead's own word too when another lead's check has brought the home back for the others. */
    private boolean ownHomeStopped(InventoryIntake result, LandlordParty party) {
        List<InventoryIntake> completed = intakes.findCompletedByResult(result.getResultPropertyId());
        Facts facts = facts(completed);
        OwnerProof own = facts.byId().get(result.getProofId());
        return own != null && LandlordReturnPolicy.ended(own, party.getStops()) || stopped(completed, facts, party);
    }

    private static boolean stopped(List<InventoryIntake> completedOnHome, Facts facts, LandlordParty party) {
        List<OwnerProof> named = LandlordStopChecks.latestOfEachLead(completedOnHome).stream().map(InventoryIntake::getProofId)
                .filter(Objects::nonNull).map(facts.byId()::get).filter(Objects::nonNull).toList();
        List<OwnerProof> accepted = completedOnHome.stream().map(InventoryIntake::getLeadId).distinct()
                .flatMap(lead -> facts.acceptedByLead().getOrDefault(lead, List.of()).stream()).toList();
        return LandlordReturnPolicy.stopped(OwnerRef.party(party.getId().getValue()), party.getStops(), named, accepted);
    }

    /** The proofs that the rows name and the accepted ones of their leads, each in one statement. */
    private Facts facts(Collection<InventoryIntake> completed) {
        List<String> named = completed.stream().map(InventoryIntake::getProofId).filter(Objects::nonNull).distinct().toList();
        List<String> leadIds = completed.stream().map(InventoryIntake::getLeadId).distinct().toList();
        return new Facts(proofs.findByIds(named).stream().collect(Collectors.toMap(OwnerProof::getId, Function.identity())),
                proofs.findAcceptedByLeadIds(leadIds).stream().collect(Collectors.groupingBy(proof -> proof.getBinding().leadId())));
    }

    private record Facts(Map<String, OwnerProof> byId, Map<String, List<OwnerProof>> acceptedByLead) {
    }
}
