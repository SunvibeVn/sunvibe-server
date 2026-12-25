package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.OwnerCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The counts a checker weighs before they decide: of an account's confirmation (property-create intake spec 7.1) and of
 * evidence on paper (property-create paper-owner spec 7.2). They name nobody.
 */
@Component
@RequiredArgsConstructor
class CheckSignalAssembler {

    private final IntakeEvaluator evaluator;
    private final IntakeOwners owners;
    private final IntakeLeadPort leads;
    private final OwnerRequestDomainRepository requests;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final InventoryReadRepository inventory;
    private final IntakeTrailDomainRepository trail;

    OwnerCheckContext.Signals ofAccount(IntakeLead lead, OwnerProof proof, IntakeActor actor, Instant now) {
        String creator = requests.findById(proof.getRequestId()).map(OwnerRequest::getCreatedByUserId).orElseThrow();
        List<OwnerProof> ofAccount = proofs.findByUserId(proof.getUserId());
        List<OwnerProof> ofCreator = proofs.findByRequestCreator(creator);
        Set<String> creatorProofIds = ofCreator.stream().map(OwnerProof::getId).collect(Collectors.toSet());
        List<String> otherLeads = leads.otherOpenLeadIdsOfPhone(lead.leadId(), actor.viewer());
        return new OwnerCheckContext.Signals(live(ofAccount), refused(ofAccount),
                ofAccount.stream().filter(item -> creatorProofIds.contains(item.getId())).count(), refused(ofCreator),
                otherLeads.size(), withAnotherOwner(otherLeads, proof.owner(), now));
    }

    /**
     * @param proof  the evidence the checker reads about
     * @param party  its landlord record
     * @param ofLead every proof of its lead
     */
    PaperCheckContext.Signals ofPaper(IntakeLead lead, OwnerProof proof, LandlordParty party, List<OwnerProof> ofLead,
                                      IntakeActor actor, Instant now) {
        PaperEvidence evidence = proof.evidenceOrNull();
        String recorder = evidence.recordedByUserId();
        List<OwnerProof> ofRecord = proofs.findByPartyId(evidence.partyId());
        List<PaperEvidence> onLead = ofLead.stream().filter(OwnerProof::isPaper).map(OwnerProof::evidenceOrNull).toList();
        List<String> otherLeads = leads.otherOpenLeadIdsOfPhone(lead.leadId(), actor.viewer());
        return new PaperCheckContext.Signals(live(ofRecord), refused(ofRecord),
                ofRecord.stream().filter(item -> recorder.equals(item.evidenceOrNull().recordedByUserId())).count(),
                proofs.refusedOfRecorder(recorder), otherLeads.size(), withAnotherOwner(otherLeads, proof.owner(), now),
                onLead.size(), numbers(onLead), trail.staffPhoneRefusalsOnLead(lead.leadId()),
                party.getPhone() == null ? 0 : parties.discardedWithPhone(party.getPhone()),
                proofs.otherIntakesWithFileReference(evidence.fileReference(), proof.getIntakeId()));
    }

    private long live(List<OwnerProof> items) {
        return items.stream().filter(evaluator::isLiveNow).count();
    }

    /** Only a proof that would count if it were dead needs its liveness read. */
    private long refused(List<OwnerProof> items) {
        return items.stream().filter(item -> item.countsAsRefused(false))
                .filter(item -> item.countsAsRefused(evaluator.isLiveNow(item))).count();
    }

    private long withAnotherOwner(List<String> leadIds, OwnerRef owner, Instant now) {
        return leadIds.stream().filter(id -> namesAnother(id, owner, now)).count();
    }

    /** By the live proof of the other lead, or by the home of its result; an owner that is not known is nobody else. */
    private boolean namesAnother(String leadId, OwnerRef owner, Instant now) {
        IntakeState other = evaluator.read(leads.systemFacts(List.of(leadId)).get(leadId), now);
        if (other.proofLive() && !OwnerRef.same(owner, other.proofOrNull().owner())) {
            return true;
        }
        InventoryIntake result = other.latestCompletedOrNull();
        OwnerRef ofHome = result == null ? null
                : owners.ownerOf(inventory.property(result.getResultPropertyId()).orElse(null));
        return ofHome != null && !OwnerRef.same(owner, ofHome);
    }

    /**
     * The typed phones that are still kept, and for evidence whose own is gone the record it became, unless that record has one
     * of those phones.
     */
    private long numbers(List<PaperEvidence> onLead) {
        Set<String> typed = onLead.stream().map(PaperEvidence::typedPhoneOrNull).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<LandlordPartyId> withoutTyped = onLead.stream().filter(item -> item.typedPhoneOrNull() == null)
                .map(PaperEvidence::partyId).distinct().map(LandlordPartyId::of).toList();
        return typed.size() + parties.findStandings(withoutTyped).stream()
                .filter(record -> record.phoneOrNull() == null || !typed.contains(record.phoneOrNull())).count();
    }
}
