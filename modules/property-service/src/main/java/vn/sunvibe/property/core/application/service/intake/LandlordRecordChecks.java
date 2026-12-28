package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhoneFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhonePort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.CheckInput;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What stands between a landlord record and an acceptance (property-create paper-owner spec 4.4, 7.2). The context tells a
 * checker the same before they call as the command asks under its locks. It runs in its caller's transaction.
 */
@Component
@RequiredArgsConstructor
class LandlordRecordChecks {

    /** A technical bound: ISO dates reach years that the database cannot store. */
    private static final Instant EARLIEST_CONTACT = Instant.parse("2000-01-01T00:00:00Z");

    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final StaffContactPort staffContacts;
    private final LeadPhonePort leadPhones;

    /**
     * Verified, or named by an acceptance that was not cancelled (spec 4.1). A record that waits for a recheck counts as used
     * too: its pending contact has to end first.
     */
    boolean used(LandlordParty party) {
        return party.getCheckedAt() != null || party.getRecheckSince() != null
                || proofs.acceptanceCounts(party.getId().getValue());
    }

    /**
     * Whether the record's phone is a staff phone (property-create BR-24). One without an answer counts as such, a record
     * without a phone does not.
     */
    boolean phoneNotAccepted(LandlordParty party) {
        return phoneNotAccepted(party.getPhone());
    }

    /** The same for a phone in use or one that waits. */
    boolean phoneNotAccepted(String phoneOrNull) {
        return phoneOrNull != null
                && !Boolean.FALSE.equals(staffContacts.standings(Set.of(phoneOrNull)).get(phoneOrNull));
    }

    /** A manager typed this evidence over an accepted one: its recorder is no assignee, and nobody typed a phone (BR-29). */
    boolean correction(OwnerProof evidence) {
        return parties.correctionOf(LandlordPartyId.of(evidence.owner().id()), evidence.getId()).isPresent();
    }

    /**
     * The leads whose own phone counts no more once this record gives up its phone (spec 4.6), in the order of their ids: it is that
     * very phone, or nobody can say that it is not (PL-23). Asked is each lead whose evidence of the record is in force or was
     * accepted once, a cancelled acceptance included; one that is marked for this record already is left out.
     */
    List<String> leadsLosingTheirPhone(LandlordParty party) {
        Set<String> marked = parties.dropActorsByLead(party.getId()).keySet();
        return proofs.findByPartyId(party.getId().getValue()).stream()
                .filter(proof -> proof.inForce() || proof.getOwnerCheck() == OwnerCheckState.DONE)
                .map(proof -> proof.getBinding().leadId()).distinct().sorted().filter(leadId -> !marked.contains(leadId))
                .filter(leadId -> leadPhones.facts(leadId, party.getPhone()).map(LeadPhoneFacts::samePhone).orElse(true))
                .toList();
    }

    /**
     * What a checker states about a call or a meeting.
     *
     * @throws IntakeRefusedException VALIDATION_FAILED for answers to other questions than today's, or for a time that no call has
     */
    static CheckInput stated(CheckMethod method, Instant contactedAt, List<CheckNumber> numbersUsedOrNull, LeadSender leadSentBy,
                             boolean nameMatchesPaper, String questionVersion) {
        if (!PaperCheckPolicy.QUESTION_VERSION.equals(questionVersion)) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of("questionVersion"));
        }
        if (contactedAt.isBefore(EARLIEST_CONTACT)) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of("contactedAt"));
        }
        return new CheckInput(method, contactedAt.truncatedTo(ChronoUnit.MICROS),
                numbersUsedOrNull == null ? null : Set.copyOf(numbersUsedOrNull), leadSentBy, nameMatchesPaper);
    }

    /** A lead's phone that nobody could say anything about refuses every check, and no field of the body is wrong then. */
    static void requireEnough(CheckInput input, LeadPhone leadPhone, Instant now, Instant earliestAfterOrNull,
                              List<String> alsoMissing) {
        List<String> missing = new ArrayList<>(PaperCheckPolicy.violations(input, leadPhone, now, earliestAfterOrNull));
        missing.addAll(alsoMissing);
        if (!leadPhone.answered() || !missing.isEmpty()) {
            throw new IntakeRefusedException(IntakeError.PAPER_CHECK_INCOMPLETE, leadPhone.answered() ? missing : List.of());
        }
    }

    static ContactCheck asStored(CheckInput input) {
        return new ContactCheck(input.contactedAt(), input.method(), input.numbersUsed() == null ? Set.of() : input.numbersUsed(),
                input.leadSentBy(), PaperCheckPolicy.QUESTION_VERSION);
    }

    /** Whether this record, when it gave up its phone, took the own phone of the lead away, and nobody gave it back since. */
    boolean tookPhoneOf(String leadId, LandlordParty party) {
        return parties.dropActorsByLead(party.getId()).containsKey(leadId);
    }

    /** What is known about the lead's phone as an independent number, beside the phone the record has now. */
    LeadPhone leadPhone(String leadId, LandlordParty party) {
        LeadPhoneMarks marks = parties.leadPhoneMarks(leadId);
        LeadPhoneFacts facts = leadPhones.facts(leadId, party.getPhone()).orElse(null);
        return new LeadPhone(facts != null, facts != null && facts.staffPhone(), marks.staffSentLead(), marks.dropped(),
                facts != null && facts.samePhone());
    }

    /**
     * The same for a check of the contact (spec 4.6): beside the phone that the record would have after it, and only for a lead
     * whose evidence was accepted before the contact changed.
     */
    LeadPhone leadPhoneForRecheck(String leadId, LandlordParty waiting, LandlordParty after) {
        LeadPhone phone = leadPhone(leadId, after);
        boolean spokeBefore = proofs.findByPartyId(waiting.getId().getValue()).stream().filter(OwnerProof::accepted)
                .filter(proof -> proof.getBinding().leadId().equals(leadId))
                .anyMatch(proof -> proof.getOwnerCheckAt().isBefore(waiting.getRecheckSince()));
        return spokeBefore ? phone : phone.withoutEarlierEvidence();
    }
}
