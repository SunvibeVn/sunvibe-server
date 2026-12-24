package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.EvidenceFacts;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Whether somebody is independent enough to check evidence on paper (property-create paper-owner spec 5.1, 5.2). It runs in its
 * caller's transaction, and decides on what the rows hold there.
 */
@Component
@RequiredArgsConstructor
class LandlordCheckerChecks {

    private final IntakeWork work;
    private final SourceVisitorPort surveys;
    private final IntakeLeadPort leads;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;

    /** @param proofOrNull the evidence to check; without any, or for an account's proof, the work on the lead alone decides */
    boolean mayCheck(IntakeActor actor, IntakeLead lead, OwnerProof proofOrNull) {
        if (!actor.checkerRole()) {
            return false;
        }
        OwnerCheckerPolicy.Work worked = work.of(lead);
        Set<String> visitors = visitorsOrNull(lead.leadId());
        if (proofOrNull == null || !proofOrNull.isPaper()) {
            return !LandlordCheckerPolicy.excluded(actor.userId(),
                    new EvidenceFacts(worked, visitors, Set.of(), null, true, null, null));
        }
        LandlordParty party = parties.findById(LandlordPartyId.of(proofOrNull.owner().id())).orElseThrow();
        return !LandlordCheckerPolicy.excluded(actor.userId(), new EvidenceFacts(worked, visitors, recorders(proofOrNull),
                party.getCreatedByUserId(), party.getCheckedAt() != null, party.getNameByUserId(), party.getPhoneByUserId()));
    }

    /** Who made or recorded each survey that an intake of the lead stood on; null when one of them has no answer. */
    private Set<String> visitorsOrNull(String leadId) {
        Set<String> revisions = intakes.findByLeadId(leadId).stream().map(InventoryIntake::getSourceChecklistId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (revisions.isEmpty()) {
            return Set.of();
        }
        Map<String, SourceVisitorFacts> visits = surveys.visitors(revisions);
        Set<String> visitors = new HashSet<>();
        for (String revision : revisions) {
            SourceVisitorFacts visit = visits.get(revision);
            if (visit == null) {
                return null;
            }
            visitors.add(visit.performedBy());
            visitors.add(visit.recordedBy());
        }
        return visitors;
    }

    /** Who recorded this evidence, and any other of its intake since the last acceptance there that counts. */
    private Set<String> recorders(OwnerProof proof) {
        List<OwnerProof> ofIntake = proofs.findByLeadId(proof.getBinding().leadId()).stream()
                .filter(item -> item.isPaper() && item.getIntakeId().equals(proof.getIntakeId())).toList();
        Instant since = PaperOwnerAssembler.latestAcceptance(ofIntake).map(OwnerProof::getOwnerCheckAt).orElse(Instant.MIN);
        return Stream.concat(Stream.of(proof), ofIntake.stream()
                        .filter(item -> !item.evidenceOrNull().recordedAt().isBefore(since)))
                .map(OwnerProof::evidenceOrNull).map(PaperEvidence::recordedByUserId).collect(Collectors.toSet());
    }
}
