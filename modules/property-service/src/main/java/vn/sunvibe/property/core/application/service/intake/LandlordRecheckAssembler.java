package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.Paper;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.Papers;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.PhoneNote;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.PhoneNotes;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext.Recheck;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** What a check of a landlord's contact needs to know, as its checker reads it (property-create paper-owner spec 4.6, 7.2). */
@Component
@RequiredArgsConstructor
class LandlordRecheckAssembler {

    private static final int NEWEST_NOTES = 50;
    private static final int NEWEST_PAPERS = 250;

    private final LandlordRecordChecks records;
    private final LandlordStopChecks stops;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;

    /** Null while the contact of this record waits for no check. The lead's phone is read beside the new phone, if one waits. */
    Recheck recheckOrNull(IntakeState state, LandlordParty party, boolean mayRecheck, Instant now) {
        if (party.getRecheckSince() == null) {
            return null;
        }
        boolean newPhone = party.getPendingPhone() != null;
        LeadPhone leadPhone = records.leadPhoneForRecheck(state.lead().leadId(), party,
                newPhone ? party.rechecked(true, now) : party);
        Optional<LeadPhoneReason> unusable = PaperCheckPolicy.unusable(leadPhone);
        return new Recheck(mayRecheck, stops.earliestAfterForRecheck(state, party.getId()).orElse(null),
                newPhone ? leadPhone.sameAsRecord() : null, unusable.isEmpty(), unusable.map(LeadPhoneReason::name).orElse(null),
                party.getPendingName() == null ? null : papers(party.getId()));
    }

    PhoneNotes phoneReleases(LandlordPartyId partyId, String leadId) {
        return notes(partyId, LandlordPartyHistoryType.PHONE_RELEASED, leadId);
    }

    PhoneNotes phoneRestorations(LandlordPartyId partyId, String leadId) {
        return notes(partyId, LandlordPartyHistoryType.LEAD_PHONE_RESTORED, leadId);
    }

    private PhoneNotes notes(LandlordPartyId partyId, LandlordPartyHistoryType type, String leadId) {
        return new PhoneNotes(parties.countOfType(partyId, type), parties.newestOfType(partyId, type, NEWEST_NOTES).stream()
                .map(entry -> new PhoneNote(entry.occurredAt(), entry.basisOrNull(), leadId.equals(entry.leadIdOrNull()))).toList());
    }

    private Papers papers(LandlordPartyId partyId) {
        List<PaperEvidence> accepted = proofs.findByPartyId(partyId.getValue()).stream().filter(OwnerProof::accepted)
                .sorted(Comparator.comparing(OwnerProof::getOwnerCheckAt).thenComparing(OwnerProof::getId).reversed())
                .map(OwnerProof::evidenceOrNull).toList();
        return new Papers(accepted.size(), accepted.stream().limit(NEWEST_PAPERS)
                .map(paper -> new Paper(paper.documentType().name(), paper.documentDate(), paper.fileReference())).toList());
    }
}
