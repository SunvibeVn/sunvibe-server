package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.policy.intake.AccountConfirmationPolicy;
import vn.sunvibe.property.core.domain.policy.intake.AccountConfirmationPolicy.Say;
import vn.sunvibe.property.core.domain.policy.intake.OldConfirmationPolicy;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OldConfirmationAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Which accounts that confirmed a lead can still stop what staff do there on paper, and what the landlord may answer about them
 * (property-create paper-owner spec 4.7, PL-49), as the policies say from what is stored now. It runs in its caller's transaction;
 * a command reads it once the lead is held, for the confirmations, the evidence and the answers of a lead change under its lock
 * alone.
 */
@Component
@RequiredArgsConstructor
class AccountConfirmationChecks {

    /** The event of an account that tried to withdraw after the landlord on paper had agreed that it has no say any more. */
    static final String NOT_COUNTED_EVENT = "OWNER_WITHDRAWAL_NOT_COUNTED";

    private final OwnerPathChecks ownerPaths;
    private final LandlordCheckerChecks checkers;
    private final OwnerProofDomainRepository proofs;
    private final OldConfirmationAnswerDomainRepository answers;
    private final OwnerWithdrawalDomainRepository withdrawals;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    /** The confirmations and the evidence of one lead, with what its landlord said about them, the first answer first. */
    record OfLead(String leadId, List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {

        Say say(String userId) {
            return AccountConfirmationPolicy.say(userId, proofs, answers);
        }

        boolean anyHasSay() {
            return AccountConfirmationPolicy.anyHasSay(proofs, answers);
        }

        Optional<OldConfirmationAnswer> latestYes() {
            return AccountConfirmationPolicy.latestYes(proofs, answers);
        }

        boolean holds(OldConfirmationAnswer answer) {
            return AccountConfirmationPolicy.holds(answer, proofs, answers);
        }

        boolean managerChecked() {
            return AccountConfirmationPolicy.managerChecked(proofs);
        }
    }

    OfLead read(String leadId) {
        return read(leadId, proofs.findByLeadId(leadId));
    }

    /** @param ofLead every proof of the lead, as the caller has just read them */
    OfLead read(String leadId, List<OwnerProof> ofLead) {
        return new OfLead(leadId, ofLead, answers.findByLeadId(leadId));
    }

    /**
     * Whether this account has a say, or had one until the landlord answered. Whoever has not given the password yet is told no
     * more than this, so an answer of the landlord shows nowhere.
     */
    boolean everHadSay(String userId, String leadId) {
        return AccountConfirmationPolicy.say(userId, proofs.findByLeadId(leadId), List.of()) != Say.NONE;
    }

    /**
     * Whoever may check this evidence and also the lead's latest evidence on paper: a yes may rest on that one, so somebody who
     * had a part in it neither ends the yes nor reads of it. That they may check the evidence they name is the caller's question.
     */
    boolean mayAnswer(IntakeActor actor, IntakeLead lead, OwnerProof named) {
        OwnerProof latest = proofs.latestPaperOnLead(lead.leadId()).orElseThrow();
        return latest.getId().equals(named.getId()) || checkers.mayCheck(actor, lead, latest);
    }

    /**
     * What keeps the landlord's yes from being stored with this evidence, whatever call it comes from; null when nothing does. The
     * check context says the same before the call as the command asks under its locks.
     */
    IntakeError whyNoYes(IntakeState state, OwnerProof evidence, LandlordParty party, OfLead ofLead) {
        if (!ownerPaths.onPaperWhateverTheSwitch(state)) {
            return IntakeError.OWNER_PATH_CLOSED;
        }
        if (!evidence.accepted() && !acceptable(state, evidence, party)) {
            return IntakeError.INTAKE_STATE;
        }
        OwnerProof latest = AccountConfirmationPolicy.latestOnPaper(ofLead.proofs()).orElseThrow();
        if (!latest.owner().equals(evidence.owner())) {
            return IntakeError.CONCURRENT_MODIFICATION;
        }
        return ofLead.anyHasSay() || triedSinceTheCall(ofLead) ? null : IntakeError.INTAKE_STATE;
    }

    /** Whether there is anything that the landlord's no or a doubt would change. */
    boolean canBeUndone(OfLead ofLead) {
        return ofLead.anyHasSay() || ofLead.latestYes().isPresent();
    }

    /** What the call for a yes has to come after; null when nothing on the lead ever asked for that. */
    Instant callAfterOrNull(OfLead ofLead, LandlordParty party) {
        return OldConfirmationPolicy.callAfterOrNull(ofLead.proofs(), ofLead.answers(),
                withdrawals.latestRecordedAt(ofLead.leadId()).orElse(null), parties.lastStopAt(party.getId()).orElse(null));
    }

    /** When an account without a say last tried to withdraw on this lead, whatever was answered since. */
    Optional<Instant> lastTriedInVain(String leadId) {
        return trail.latestOnLead(leadId, NOT_COUNTED_EVENT);
    }

    /** Evidence that an acceptance would take: it waits on the current intake, and nothing ended it since. */
    private static boolean acceptable(IntakeState state, OwnerProof evidence, LandlordParty party) {
        return state.proofLive() && evidence.getId().equals(state.proofOrNull().getId()) && evidence.waitsForCheck()
                && evidence.sameCounter(party.getStops())
                && evidence.evidenceOrNull().documentType() != PaperDocumentType.AUTHORIZATION;
    }

    /** An account goes on trying although nothing it does counts, so the landlord is asked once more. */
    private boolean triedSinceTheCall(OfLead ofLead) {
        return ofLead.latestYes().filter(yes -> lastTriedInVain(ofLead.leadId())
                .filter(tried -> tried.isAfter(yes.contactedAtOrNull())).isPresent()).isPresent();
    }
}
