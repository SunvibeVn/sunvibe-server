package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhoneFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhonePort;
import vn.sunvibe.property.core.application.shared.external.user.CheckerDirectoryPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.RecordFacts;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Whether a landlord's contact could still be checked once somebody has changed or released it (property-create paper-owner spec
 * 4.6; property-create E-29). It asks more than any other question about a record, so a command asks it last. In its caller's
 * transaction.
 */
@Component
@RequiredArgsConstructor
class LandlordDeadEndChecks {

    private final LandlordCheckerChecks checkers;
    private final CheckerDirectoryPort directory;
    private final LeadPhonePort leadPhones;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;

    /**
     * @param checkersLeft    who may check at all and would have no part in the record
     * @param leadNumbersLeft leads that spoke for the landlord before, and whose own phone could still be called
     */
    record DeadEnd(int checkersLeft, int leadNumbersLeft) {
    }

    /** As it would be after this user has changed the contact, or released the phone, of the record as it is now. */
    DeadEnd after(LandlordParty party, String leadId, String actorUserId, boolean release) {
        RecordFacts facts = checkers.recordFacts(release ? party.released(IntakeCommandSupport.now()) : party, leadId);
        long checkersLeft = directory.activeCheckers().stream()
                .filter(user -> !user.equals(actorUserId) && !LandlordCheckerPolicy.excluded(user, facts)).count();
        return new DeadEnd(Math.toIntExact(checkersLeft), leadNumbersLeft(party, release));
    }

    /** What the check of a contact takes for an independent number: spec 4.4, of evidence that was accepted before the mark. */
    private int leadNumbersLeft(LandlordParty party, boolean release) {
        Instant mark = party.getRecheckSince();
        Set<String> leadIds = proofs.findByPartyId(party.getId().getValue()).stream().filter(OwnerProof::accepted)
                .filter(proof -> mark == null || proof.getOwnerCheckAt().isBefore(mark))
                .map(proof -> proof.getBinding().leadId()).collect(Collectors.toSet());
        Map<String, LeadPhoneMarks> marks = parties.leadPhoneMarks(leadIds);
        return Math.toIntExact(leadIds.stream()
                .filter(leadId -> !marks.get(leadId).staffSentLead() && !marks.get(leadId).dropped())
                .filter(leadId -> leadPhones.facts(leadId, party.getPhone())
                        .filter(phone -> serves(phone, release)).isPresent()).count());
    }

    /** A release drops the lead's own phone where it is the one that is given up. */
    private static boolean serves(LeadPhoneFacts phone, boolean release) {
        return !phone.staffPhone() && !(release && phone.samePhone());
    }
}
