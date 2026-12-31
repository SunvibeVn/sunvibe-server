package vn.sunvibe.property.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.command.CaseOwnerAnswerCommand;
import vn.sunvibe.property.core.application.command.LandlordContactChangeCommand;
import vn.sunvibe.property.core.application.command.LandlordContactCheckCommand;
import vn.sunvibe.property.core.application.command.LandlordCorrectionCommand;
import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;
import vn.sunvibe.property.core.application.command.LandlordLeadPhoneCommand;
import vn.sunvibe.property.core.application.command.LandlordPhoneReleaseCommand;
import vn.sunvibe.property.core.application.command.LandlordWithdrawalCommand;
import vn.sunvibe.property.core.application.command.OldConfirmationAnswerCommand;
import vn.sunvibe.property.core.application.command.PaperCancellationCommand;
import vn.sunvibe.property.core.application.command.PaperCheckCommand;
import vn.sunvibe.property.core.application.command.PaperRefusalCommand;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.presentation.dto.request.landlord.CaseOwnerAnswerRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordContactCheckRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordContactRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordCorrectionRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordEvidenceRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordLeadPhoneRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordPhoneReleaseRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordWithdrawalRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.OldConfirmationAnswerRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckCancellationRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckRefusalRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckRequest;

/** The bodies of the landlord commands as commands (property-create paper-owner spec 7.1). */
@Component
public class LandlordRequestConverter {

    public LandlordEvidenceCommand toCommand(LandlordEvidenceRequest request) {
        return new LandlordEvidenceCommand(request.fullName(), request.phone(), request.documentType(), request.documentDate(),
                request.fileReference(), request.expectedVersion());
    }

    public LandlordCorrectionCommand toCommand(LandlordCorrectionRequest request) {
        return new LandlordCorrectionCommand(request.proofId(), request.fullName(), request.documentType(), request.documentDate(),
                request.fileReference(), request.landlordVersion(), request.expectedVersion());
    }

    public LandlordContactChangeCommand toCommand(LandlordContactRequest request) {
        return new LandlordContactChangeCommand(request.proofId(), request.fullName(), request.phone(), request.landlordVersion(),
                request.affectedProperties(), request.deadEndConfirmed());
    }

    public LandlordPhoneReleaseCommand toCommand(LandlordPhoneReleaseRequest request) {
        return new LandlordPhoneReleaseCommand(request.proofId(), request.landlordVersion(), request.affectedProperties(),
                request.basis(), request.deadEndConfirmed());
    }

    public LandlordContactCheckCommand toCommand(LandlordContactCheckRequest request) {
        return new LandlordContactCheckCommand(request.proofId(), request.landlordVersion(), request.outcome(), request.method(),
                request.contactedAt(), request.numbersUsed(), request.leadSentBy(), request.nameMatchesPaper(),
                request.questionVersion(), request.basis());
    }

    public LandlordLeadPhoneCommand toCommand(LandlordLeadPhoneRequest request) {
        return new LandlordLeadPhoneCommand(request.proofId(), request.landlordVersion(), request.basis());
    }

    public PaperCheckCommand toCommand(PaperCheckRequest request) {
        return new PaperCheckCommand(request.proofId(), request.landlordVersion(), request.method(), request.contactedAt(),
                request.numbersUsed(), request.leadSentBy(), request.nameMatchesPaper(), request.stoppedPropertyCode(),
                request.stillWantsAdvertising(), request.questionVersion(), request.basis(), request.expectedVersion());
    }

    public PaperRefusalCommand toCommand(PaperCheckRefusalRequest request) {
        return new PaperRefusalCommand(request.proofId(), request.reason(), request.leadSentBy().name(), request.basis(),
                request.expectedVersion());
    }

    public PaperCancellationCommand toCommand(PaperCheckCancellationRequest request) {
        return new PaperCancellationCommand(request.proofId(), request.landlordVersion(), request.basis(),
                request.expectedVersion());
    }

    public OldConfirmationAnswerCommand toCommand(OldConfirmationAnswerRequest request) {
        return new OldConfirmationAnswerCommand(request.proofId(), request.answer(), request.confirmedBy(), request.method(),
                request.contactedAt(), request.numbersUsed(), request.leadSentBy().name(), request.questionVersion(),
                request.basis());
    }

    public LandlordWithdrawalCommand toCommand(LandlordWithdrawalRequest request) {
        return new LandlordWithdrawalCommand(request.scope(),
                new WithdrawalReport(request.toldOn(), request.channel(), request.informant()), request.expectedVersion(),
                request.proofId(), request.landlordVersion(), request.affectedProperties());
    }

    public CaseOwnerAnswerCommand toCommand(CaseOwnerAnswerRequest request) {
        return new CaseOwnerAnswerCommand(request.proofId(), request.otherProofId(), request.answer(), request.basis(),
                request.expectedVersion());
    }
}
