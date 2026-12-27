package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffDirectoryPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView.Entries;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView.Entry;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalsView.StopTarget;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Use Case Implementation - what a withdrawal on a lead needs (property-create paper-owner spec 5.1, 7.1). It answers wherever
 * the command does, whatever became of the path or the lead. Its assignee gets what the home of the lead needs and nothing of
 * the landlord's record.
 */
@Service
@RequiredArgsConstructor
public class LandlordWithdrawalReadService implements LandlordWithdrawalReadUseCase {

    private static final int NEWEST = 50;

    private final IntakeLeadPort leads;
    private final IntakeCommandSupport support;
    private final IntakeEvaluator evaluator;
    private final PaperOwnerAssembler paperOwners;
    private final LandlordPartyDomainRepository parties;
    private final PropertyOwnershipDomainRepository ownerships;
    private final OwnerWithdrawalDomainRepository withdrawals;
    private final StaffDirectoryPort staff;

    @Override
    @Transactional(readOnly = true)
    public LandlordWithdrawalsView read(String leadId, IntakeActor actor, String proofIdOrNull) {
        IntakeLead lead = leads.findVisible(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        if (!actor.manager()) {
            support.requireAssignee(lead.assigneeOrNull(), actor);
        }
        Instant now = IntakeCommandSupport.now();
        IntakeState state = evaluator.read(lead, now);
        support.requireLandlordEverNamed(state);
        if (!actor.manager()) {
            return new LandlordWithdrawalsView(List.of(WithdrawalScope.PROPERTY), state.versionOrNull(), null, null);
        }
        StopTarget landlord = paperOwners.acceptance(leadId, proofIdOrNull).map(proof -> target(proof, now)).orElse(null);
        return new LandlordWithdrawalsView(landlord == null ? List.of(WithdrawalScope.PROPERTY)
                : List.of(WithdrawalScope.PROPERTY, WithdrawalScope.LANDLORD), state.versionOrNull(), landlord, recorded(leadId));
    }

    private StopTarget target(OwnerProof accepted, Instant now) {
        LandlordParty party = parties.findById(LandlordPartyId.of(accepted.owner().id())).orElseThrow();
        return new StopTarget(accepted.getId(), party.getVersion(),
                Math.toIntExact(ownerships.countHomesOf(party.getId(), IntakeCommandSupport.today(now))));
    }

    private Entries recorded(String leadId) {
        List<OwnerWithdrawal> newest = withdrawals.findNewestByLead(leadId, NEWEST);
        Map<String, String> names = staff.displayNames(newest.stream().map(OwnerWithdrawal::recordedByUserId).distinct().toList());
        return new Entries(withdrawals.countByLead(leadId), newest.stream().map(row -> new Entry(row.report().toldOn(),
                row.report().channel(), row.report().informant(), row.recordedAt(), names.get(row.recordedByUserId()))).toList());
    }
}
