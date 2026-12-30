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
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The counts a checker weighs before they decide: of an account's confirmation (property-create intake spec 7.1) and of
 * evidence on paper (property-create paper-owner spec 7.2). They name nobody.
 */
@Component
@RequiredArgsConstructor
class CheckSignalAssembler {

    private final LiveProofs liveProofs;
    private final IntakeOwners owners;
    private final IntakeLeadPort leads;
    private final OwnerRequestDomainRepository requests;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    OwnerCheckContext.Signals ofAccount(IntakeLead lead, OwnerProof proof, IntakeActor actor) {
        String creator = requests.findById(proof.getRequestId()).map(OwnerRequest::getCreatedByUserId).orElseThrow();
        List<OwnerProof> ofAccount = proofs.findByUserId(proof.getUserId());
        List<OwnerProof> ofCreator = proofs.findByRequestCreator(creator);
        Set<String> creatorProofIds = ofCreator.stream().map(OwnerProof::getId).collect(Collectors.toSet());
        List<String> otherLeads = leads.otherOpenLeadIdsOfPhone(lead.leadId(), actor.viewer());
        // Of the creator's proofs only one that would count as refused if it were dead needs its liveness read
        Set<String> live = liveProofs.idsAmong(Stream.concat(ofAccount.stream(),
                ofCreator.stream().filter(item -> item.countsAsRefused(false))).toList());
        return new OwnerCheckContext.Signals(live(ofAccount, live), refused(ofAccount, live),
                ofAccount.stream().filter(item -> creatorProofIds.contains(item.getId())).count(), refused(ofCreator, live),
                otherLeads.size(), withAnotherOwner(otherLeads, proof.owner()));
    }

    /**
     * @param proof  the evidence the checker reads about
     * @param party  its landlord record
     * @param ofLead every proof of its lead
     */
    PaperCheckContext.Signals ofPaper(IntakeLead lead, OwnerProof proof, LandlordParty party, List<OwnerProof> ofLead,
                                      IntakeActor actor) {
        PaperEvidence evidence = proof.evidenceOrNull();
        String recorder = evidence.recordedByUserId();
        List<OwnerProof> ofRecord = proofs.findByPartyId(evidence.partyId());
        List<PaperEvidence> onLead = ofLead.stream().filter(OwnerProof::isPaper).map(OwnerProof::evidenceOrNull).toList();
        List<String> otherLeads = leads.otherOpenLeadIdsOfPhone(lead.leadId(), actor.viewer());
        Set<String> live = liveProofs.idsAmong(ofRecord);
        return new PaperCheckContext.Signals(live(ofRecord, live), refused(ofRecord, live),
                ofRecord.stream().filter(item -> recorder.equals(item.evidenceOrNull().recordedByUserId())).count(),
                proofs.refusedOfRecorder(recorder), otherLeads.size(), withAnotherOwner(otherLeads, proof.owner()),
                onLead.size(), numbers(onLead), trail.staffPhoneRefusalsOnLead(lead.leadId()),
                party.getPhone() == null ? 0 : parties.discardedWithPhone(party.getPhone()),
                proofs.otherIntakesWithFileReference(evidence.fileReference(), proof.getIntakeId()));
    }

    private static long live(List<OwnerProof> items, Set<String> liveIds) {
        return items.stream().filter(item -> liveIds.contains(item.getId())).count();
    }

    private static long refused(List<OwnerProof> items, Set<String> liveIds) {
        return items.stream().filter(item -> item.countsAsRefused(liveIds.contains(item.getId()))).count();
    }

    /** By the live proof of the other lead, or by the home of its result; an owner that is not known is nobody else. */
    private long withAnotherOwner(List<String> leadIds, OwnerRef owner) {
        Collection<LiveProofs.OfLead> others = liveProofs.ofLeads(Set.copyOf(leadIds)).values();
        Map<String, OwnerRef> ownerByHome = owners.ownersOf(others.stream().map(LiveProofs.OfLead::latestCompletedOrNull)
                .filter(Objects::nonNull).map(InventoryIntake::getResultPropertyId).collect(Collectors.toSet()));
        return others.stream().filter(other -> namesAnother(other, owner, ownerByHome)).count();
    }

    private static boolean namesAnother(LiveProofs.OfLead other, OwnerRef owner, Map<String, OwnerRef> ownerByHome) {
        if (other.liveProofOrNull() != null && !OwnerRef.same(owner, other.liveProofOrNull().owner())) {
            return true;
        }
        InventoryIntake result = other.latestCompletedOrNull();
        OwnerRef ofHome = result == null ? null : ownerByHome.get(result.getResultPropertyId());
        return ofHome != null && !OwnerRef.same(owner, ofHome);
    }

    /**
     * The different phones that are still known: the typed ones, and for evidence whose own is gone that of the record it became.
     * A record without a phone any more stands for one of its own.
     */
    private long numbers(List<PaperEvidence> onLead) {
        List<LandlordPartyId> withoutTyped = onLead.stream().filter(item -> item.typedPhoneOrNull() == null)
                .map(PaperEvidence::partyId).distinct().map(LandlordPartyId::of).toList();
        List<LandlordStandingFacts> records = parties.findStandings(withoutTyped);
        long known = Stream.concat(onLead.stream().map(PaperEvidence::typedPhoneOrNull),
                records.stream().map(LandlordStandingFacts::phoneOrNull)).filter(Objects::nonNull).distinct().count();
        return known + records.stream().filter(record -> record.phoneOrNull() == null).count();
    }
}
