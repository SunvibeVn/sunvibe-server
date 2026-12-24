package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.LandlordReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.PaperOwnerState;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;

/**
 * Use Case Implementation - what the assignee reads about the landlord (property-create paper-owner spec 5.3). Not read-only:
 * it writes the access log row (spec 9.2). Every field comes from one evidence, the latest of the current row; without any
 * there, what was typed on an earlier row of the lead is still shown, and the state is NONE.
 */
@Service
@RequiredArgsConstructor
public class LandlordReadService implements LandlordReadUseCase {

    private static final String READ = "LANDLORD_READ";

    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final PaperOwnerAssembler paperOwners;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    @Override
    @Transactional
    public LandlordView read(String leadId, IntakeActor actor) {
        IntakeLead lead = leads.findVisible(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        Instant now = IntakeCommandSupport.now();
        IntakeState state = evaluator.read(lead, now);
        OwnerProof ofRow = paperOwners.latest(state);
        PaperOwnerState paperState = paperOwners.state(state, ofRow);
        OwnerProof shown = ofRow != null ? ofRow : proofs.latestPaperOnLead(leadId).orElse(null);
        String currentRow = state.currentOrNull() == null ? null : state.currentOrNull().getId();
        trail.recordLandlordAccess(actor.userId(), leadId, shown == null ? currentRow : shown.getIntakeId(),
                shown == null ? null : shown.owner().id(), READ, now);
        if (shown == null) {
            return new LandlordView(paperState.name(), null, null, null, null, null, null);
        }
        PaperEvidence evidence = shown.evidenceOrNull();
        String fullName = evidence.nameOnDocumentOrNull();
        String phone = evidence.typedPhoneOrNull();
        if (ofRow != null && ofRow.accepted() && ofRow.inForce()) {
            LandlordParty party = parties.findById(LandlordPartyId.of(evidence.partyId())).orElseThrow();
            fullName = party.getFullName();
            phone = party.getPhone();
        }
        return new LandlordView(paperState.name(), PaperOwnerAssembler.refusalReason(paperState, evidence), fullName, phone,
                evidence.documentType().name(), evidence.documentDate(), evidence.fileReference());
    }
}
