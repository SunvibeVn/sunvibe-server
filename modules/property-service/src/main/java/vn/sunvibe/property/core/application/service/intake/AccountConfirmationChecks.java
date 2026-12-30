package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.policy.intake.AccountConfirmationPolicy;
import vn.sunvibe.property.core.domain.policy.intake.AccountConfirmationPolicy.Say;
import vn.sunvibe.property.core.domain.repository.OldConfirmationAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.List;

/**
 * Which accounts that confirmed a lead can still stop what staff do there on paper (property-create paper-owner spec 4.7, PL-49),
 * as {@link AccountConfirmationPolicy} says from what is stored now. It runs in its caller's transaction; a command reads it once
 * the lead is held, for nothing that it asks can change from there on.
 */
@Component
@RequiredArgsConstructor
class AccountConfirmationChecks {

    private final OwnerProofDomainRepository proofs;
    private final OldConfirmationAnswerDomainRepository answers;

    /** The confirmations and the evidence of one lead, with what its landlord said about them. */
    record OfLead(List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {

        Say say(String userId) {
            return AccountConfirmationPolicy.say(userId, proofs, answers);
        }
    }

    OfLead read(String leadId) {
        return new OfLead(proofs.findByLeadId(leadId), answers.findByLeadId(leadId));
    }

    /**
     * Whether this account has a say, or had one until the landlord answered. Whoever has not given the password yet is told no
     * more than this, so an answer of the landlord shows nowhere.
     */
    boolean everHadSay(String userId, String leadId) {
        return AccountConfirmationPolicy.say(userId, proofs.findByLeadId(leadId), List.of()) != Say.NONE;
    }
}
