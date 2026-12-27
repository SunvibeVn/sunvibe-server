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
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - what the assignee and a manager read about the landlord (property-create paper-owner spec 5.3).
 * Not read-only: it writes the access log row (spec 9.2). Every field of an assignee comes from one evidence, the latest of the
 * current row; without any there, what was typed on an earlier row of the lead is still shown, and the state is NONE. A manager
 * who has no part in the lead reads the record behind an acceptance instead, as soon as there is one.
 */
@Service
@RequiredArgsConstructor
public class LandlordReadService implements LandlordReadUseCase {

    private static final String READ = "LANDLORD_READ";
    /** The form of an id: no other text reaches the database, which refuses a NUL character. */
    private static final Pattern ID = Pattern.compile("[0-9A-Za-z-]{1,26}");

    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final PaperOwnerAssembler paperOwners;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    @Override
    @Transactional
    public LandlordView read(String leadId, IntakeActor actor, String proofIdOrNull) {
        IntakeLead lead = leads.findVisible(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        Instant now = IntakeCommandSupport.now();
        IntakeState state = evaluator.readToShow(lead, now);
        OwnerProof ofRow = paperOwners.latest(state);
        PaperOwnerState paperState = paperOwners.state(state, ofRow);
        OwnerProof latest = proofs.latestPaperOnLead(leadId).orElse(null);
        String refusalReason = ofRow == null ? null : PaperOwnerAssembler.refusalReason(paperState, ofRow.evidenceOrNull());
        OwnerProof accepted = readsAsAssignee(lead, latest, actor) ? null : accepted(leadId, proofIdOrNull);
        if (accepted != null) {
            trail.recordLandlordAccess(actor.userId(), leadId, accepted.getIntakeId(), accepted.owner().id(), READ, now);
            return managed(paperState, refusalReason, accepted);
        }
        OwnerProof shown = ofRow != null ? ofRow : latest;
        String currentRow = state.currentOrNull() == null ? null : state.currentOrNull().getId();
        trail.recordLandlordAccess(actor.userId(), leadId, shown == null ? currentRow : shown.getIntakeId(),
                shown == null ? null : shown.owner().id(), READ, now);
        if (shown == null) {
            return new LandlordView(paperState.name(), null, null, null, null, null, null, null);
        }
        PaperEvidence evidence = shown.evidenceOrNull();
        String fullName = evidence.nameOnDocumentOrNull();
        String phone = evidence.typedPhoneOrNull();
        if (ofRow != null && ofRow.accepted() && ofRow.inForce()) {
            LandlordParty party = partyOf(ofRow);
            fullName = party.getFullName();
            phone = party.getPhone();
        }
        return new LandlordView(paperState.name(), refusalReason, fullName, phone, evidence.documentType().name(),
                evidence.documentDate(), evidence.fileReference(), null);
    }

    /** The assignee now, and whoever recorded the latest evidence, also with a manager role: what they may learn is spec 5.3. */
    private static boolean readsAsAssignee(IntakeLead lead, OwnerProof latestOrNull, IntakeActor actor) {
        return !actor.manager() || actor.userId().equals(lead.assigneeOrNull())
                || latestOrNull != null && actor.userId().equals(latestOrNull.evidenceOrNull().recordedByUserId());
    }

    /** The acceptance that was asked for, or the latest one; one that was cancelled, or is no acceptance here, is not found. */
    private OwnerProof accepted(String leadId, String proofIdOrNull) {
        if (proofIdOrNull == null) {
            return PaperOwnerAssembler.latestAcceptance(proofs.findByLeadId(leadId)).orElse(null);
        }
        return Optional.of(proofIdOrNull).filter(ID.asMatchPredicate()).flatMap(id -> proofs.findOnLead(leadId, id))
                .filter(OwnerProof::isPaper).filter(OwnerProof::accepted).orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
    }

    /** The state stays that of the lead's block, whichever acceptance is shown. */
    private LandlordView managed(PaperOwnerState paperState, String refusalReason, OwnerProof accepted) {
        PaperEvidence evidence = accepted.evidenceOrNull();
        LandlordParty party = partyOf(accepted);
        return new LandlordView(paperState.name(), refusalReason, party.getFullName(), party.getPhone(),
                evidence.documentType().name(), evidence.documentDate(), evidence.fileReference(),
                new LandlordView.Managed(accepted.getId(), party.getVersion(), party.getState().name(), party.getRecheckSince(),
                        party.getPendingName(), party.getPendingPhone()));
    }

    private LandlordParty partyOf(OwnerProof proof) {
        return parties.findById(LandlordPartyId.of(proof.owner().id())).orElseThrow();
    }
}
