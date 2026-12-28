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
import java.util.Comparator;
import java.util.List;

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

    private final IntakeLeadPort leads;
    private final IntakeEvaluator evaluator;
    private final PaperOwnerAssembler paperOwners;
    private final LandlordStopAssembler stops;
    private final LandlordRecordChecks records;
    private final LandlordDeadEndChecks deadEnds;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    @Override
    @Transactional
    public LandlordView read(String leadId, IntakeActor actor, String proofIdOrNull) {
        IntakeLead lead = leads.findVisible(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        Instant now = IntakeCommandSupport.now();
        return shown(evaluator.readToShow(lead, now), actor, proofIdOrNull, now);
    }

    /**
     * What a command about the landlord answers, in its transaction and after its writes: what {@link #read} would, for the
     * same caller and with the same row of the log.
     */
    public LandlordView answer(IntakeLead lead, IntakeActor actor, String proofIdOrNull, Instant now) {
        return shown(evaluator.read(lead, now), actor, proofIdOrNull, now);
    }

    private LandlordView shown(IntakeState state, IntakeActor actor, String proofIdOrNull, Instant now) {
        IntakeLead lead = state.lead();
        String leadId = lead.leadId();
        OwnerProof ofRow = paperOwners.latest(state);
        PaperOwnerState paperState = paperOwners.state(state, ofRow);
        OwnerProof latest = proofs.latestPaperOnLead(leadId).orElse(null);
        String refusalReason = ofRow == null ? null : PaperOwnerAssembler.refusalReason(paperState, ofRow.evidenceOrNull());
        boolean asAssignee = readsAsAssignee(lead, latest, actor);
        List<OwnerProof> ofLead = asAssignee ? List.of() : proofs.findByLeadId(leadId);
        OwnerProof accepted = asAssignee ? null : PaperOwnerAssembler.acceptance(ofLead, proofIdOrNull).orElse(null);
        if (accepted != null) {
            trail.recordLandlordAccess(actor.userId(), leadId, accepted.getIntakeId(), accepted.owner().id(), READ, now);
            return managed(leadId, paperState, refusalReason, accepted, ofLead, actor, now);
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
        if (ofRow != null && paperOwners.showsRecord(ofRow)) {
            LandlordParty party = partyOf(ofRow);
            fullName = party.getFullName();
            phone = party.getPhone();
        }
        return new LandlordView(paperState.name(), refusalReason, fullName, phone, evidence.documentType().name(),
                evidence.documentDate(), evidence.fileReference(), null);
    }

    /** The assignee now, and whoever recorded the latest evidence, also with a manager role: what they may learn is spec 5.3. */
    private boolean readsAsAssignee(IntakeLead lead, OwnerProof latestOrNull, IntakeActor actor) {
        return !actor.manager() || actor.userId().equals(lead.assigneeOrNull())
                || latestOrNull != null && actor.userId().equals(lastRecorderOrNull(lead.leadId(), latestOrNull));
    }

    /** What a manager typed over accepted evidence was not recorded for the lead, so it is passed over (PL-18). */
    private String lastRecorderOrNull(String leadId, OwnerProof latest) {
        OwnerProof recorded = !records.correction(latest) ? latest
                : proofs.findByLeadId(leadId).stream().filter(proof -> proof.isPaper() && !records.correction(proof))
                        .max(Comparator.comparing((OwnerProof proof) -> proof.evidenceOrNull().recordedAt())
                                .thenComparing(OwnerProof::getId)).orElse(null);
        return recorded == null ? null : recorded.evidenceOrNull().recordedByUserId();
    }

    /** The state stays that of the lead's block, whichever acceptance is shown. */
    private LandlordView managed(String leadId, PaperOwnerState paperState, String refusalReason, OwnerProof accepted,
                                 List<OwnerProof> ofLead, IntakeActor actor, Instant now) {
        PaperEvidence evidence = accepted.evidenceOrNull();
        LandlordParty party = partyOf(accepted);
        return new LandlordView(paperState.name(), refusalReason, party.getFullName(), party.getPhone(),
                evidence.documentType().name(), evidence.documentDate(), evidence.fileReference(),
                new LandlordView.Managed(accepted.getId(), party.getVersion(), party.getState().name(), party.getRecheckSince(),
                        party.getPendingName(), party.getPendingPhone(), stops.affectedProperties(party.getId(), now),
                        stops.stops(party.getId()), stops.withdrawals(leadId), leftOrNull(party, leadId, actor, false),
                        leftOrNull(party, leadId, actor, true), PaperOwnerAssembler.acceptancesOfOthers(ofLead, accepted).stream()
                                .map(proof -> new LandlordView.OtherRecord(proof.getId())).toList()));
    }

    /** Null for whom the command is not, and where there is no phone to release. */
    private LandlordView.CheckLeft leftOrNull(LandlordParty party, String leadId, IntakeActor actor, boolean release) {
        if (!actor.checkerRole() || release && party.getPhone() == null) {
            return null;
        }
        LandlordDeadEndChecks.DeadEnd left = deadEnds.after(party, leadId, actor.userId(), release);
        return new LandlordView.CheckLeft(left.checkersLeft(), left.leadNumbersLeft());
    }

    private LandlordParty partyOf(OwnerProof proof) {
        return parties.findById(LandlordPartyId.of(proof.owner().id())).orElseThrow();
    }
}
