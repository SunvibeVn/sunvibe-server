package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Which owner proofs are live now (property-create intake I-3, D5-10) for a set of proofs or of leads: each answered as
 * {@link IntakeEvaluator} answers it alone, with the leads, the sources, the rows and the owners' counters of the whole set
 * read once. Inside the caller's transaction only.
 */
@Component
@RequiredArgsConstructor
class LiveProofs {

    private static final String MISSING_LEAD = "An intake names a lead that does not exist.";

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final IntakeLeadPort leads;
    private final SourceStandingPort sources;
    private final IntakeOwners owners;

    /**
     * What a lead stands at.
     *
     * @param liveProofOrNull       the live proof of its current row
     * @param latestCompletedOrNull its latest COMPLETED row, current or not
     */
    record OfLead(OwnerProof liveProofOrNull, InventoryIntake latestCompletedOrNull) {
    }

    /** The ids of the live ones among these, as {@link IntakeEvaluator#isLiveNow} answers each. */
    Set<String> idsAmong(Collection<OwnerProof> items) {
        List<OwnerProof> inForce = items.stream().filter(OwnerProof::inForce).toList();
        if (inForce.isEmpty()) {
            return Set.of();
        }
        Map<String, InventoryIntake> rows = intakes.findByIds(inForce.stream().map(OwnerProof::getIntakeId).distinct().toList())
                .stream().collect(Collectors.toMap(InventoryIntake::getId, Function.identity()));
        Map<String, SourceFacts> facts = sourceFacts(rows.values().stream().map(InventoryIntake::getLeadId)
                .collect(Collectors.toSet()));
        IntakeOwners.Standings standings = standingsOf(inForce);
        Set<String> live = new HashSet<>();
        for (OwnerProof proof : inForce) {
            InventoryIntake row = rows.get(proof.getIntakeId());
            if (row == null) {
                throw new IllegalStateException("A proof names a row that does not exist.");
            }
            if (CurrentRowPolicy.sourceLive(row, facts.get(row.getLeadId()))
                    && IntakeEvaluator.proofLive(proof, row, standings.counterOf(proof.owner()))) {
                live.add(proof.getId());
            }
        }
        return live;
    }

    /** The ids of the rows among these whose source no longer counts. */
    Set<String> rowsWithoutSource(Collection<InventoryIntake> rows) {
        if (rows.isEmpty()) {
            return Set.of();
        }
        Map<String, SourceFacts> facts = sourceFacts(rows.stream().map(InventoryIntake::getLeadId).collect(Collectors.toSet()));
        return rows.stream().filter(row -> !CurrentRowPolicy.sourceLive(row, facts.get(row.getLeadId())))
                .map(InventoryIntake::getId).collect(Collectors.toSet());
    }

    /** Each lead by its id, as {@link IntakeEvaluator#read} finds its rows and the proof of the current one. */
    Map<String, OfLead> ofLeads(Set<String> leadIds) {
        if (leadIds.isEmpty()) {
            return Map.of();
        }
        Map<String, SourceFacts> facts = sourceFacts(leadIds);
        Map<String, List<InventoryIntake>> rows = intakes.findByLeadIds(leadIds).stream()
                .collect(Collectors.groupingBy(InventoryIntake::getLeadId));
        Map<String, InventoryIntake> currentByLead = new HashMap<>();
        rows.forEach((leadId, ofLead) -> CurrentRowPolicy.current(ofLead, facts.get(leadId))
                .ifPresent(row -> currentByLead.put(leadId, row)));
        Map<String, OwnerProof> proofByRow = proofs.findInForceOf(currentByLead.values().stream().map(InventoryIntake::getId)
                .toList()).stream().collect(Collectors.toMap(OwnerProof::getIntakeId, Function.identity(), (one, another) -> {
                    throw new IllegalStateException("An intake has two proofs in force.");
                }));
        IntakeOwners.Standings standings = standingsOf(proofByRow.values());
        Map<String, OfLead> answered = new HashMap<>();
        for (String leadId : leadIds) {
            InventoryIntake current = currentByLead.get(leadId);
            OwnerProof proof = current == null ? null : proofByRow.get(current.getId());
            boolean live = proof != null && IntakeEvaluator.proofLive(proof, current, standings.counterOf(proof.owner()));
            answered.put(leadId, new OfLead(live ? proof : null,
                    CurrentRowPolicy.latestCompleted(rows.getOrDefault(leadId, List.of())).orElse(null)));
        }
        return answered;
    }

    private IntakeOwners.Standings standingsOf(Collection<OwnerProof> ofProofs) {
        return owners.standings(Set.of(), ofProofs.stream().map(OwnerProof::owner).collect(Collectors.toSet()));
    }

    private Map<String, SourceFacts> sourceFacts(Set<String> leadIds) {
        Map<String, IntakeLead> leadsById = leads.systemFacts(leadIds);
        if (!leadsById.keySet().containsAll(leadIds)) {
            throw new IllegalStateException(MISSING_LEAD);
        }
        Map<String, SourceStandingFacts> standings = sources.standings(leadsById.values().stream()
                .collect(Collectors.toMap(IntakeLead::leadId, IntakeLead::intentCycle)));
        Map<String, SourceFacts> facts = new HashMap<>();
        leadsById.forEach((leadId, lead) -> {
            SourceStandingFacts source = Objects.requireNonNull(standings.get(leadId), "A set read left out a lead.");
            facts.put(leadId, IntakeEvaluator.sourceFacts(lead, source.revisionIdOrNull(), source.reasonOrNull()));
        });
        return facts;
    }
}
