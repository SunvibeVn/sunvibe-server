package vn.sunvibe.brokerage.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.brokerage.core.application.command.AgreementActivateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementCancelCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementConfirmCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementCreateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementNotSignedCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementOpenDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperItemInput;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperRecordCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRecordPhotoConsentWithdrawalCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRefuseActivationCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRejectCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementReleaseSuspensionCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementSendCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementSuspendCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementTerminateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementVersionInput;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.usecase.AgreementHistoryQuery;
import vn.sunvibe.brokerage.core.application.usecase.AgreementListQuery;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationRefusalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.ChargeUnit;
import vn.sunvibe.brokerage.core.domain.model.agreement.DepositBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeTier;
import vn.sunvibe.brokerage.core.domain.model.agreement.IntroducedBySunvibe;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.SuspensionReasonType;
import vn.sunvibe.brokerage.core.domain.model.agreement.TerminationType;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementActivationRefusalRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementActivationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementCancellationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementConfirmationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementCreateRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementDepositInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementDraftRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementDraftSubmissionRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeFormulaInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeePolicyInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeTierInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementNewDraftRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementNotSignedRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperDocumentInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperRecordRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPhotoConsentWithdrawalRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementRejectionRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementSuspensionReleaseRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementSuspensionRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementTerminationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementTermsInput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The agreement requests to their commands; a pure function of its arguments. The draft's content is built as the
 * domain values, which hold its rules; a refused value names its field as a request path (E05-S3 plan E05S3-P4).
 */
@Component
public class AgreementRequestConverter {

    private static final String TERMS = "terms.";
    private static final String FEE_POLICY = "feePolicy.";
    private static final String DOCUMENT_TYPE = "document.type";
    private static final List<String> REFUSAL_TYPES = Arrays.stream(ActivationRefusalType.values()).map(Enum::name)
            .toList();
    /** The seven agreement codes in their order (E05-S2 spec S2-D4), the allowed values of a refused state. */
    private static final List<String> AGREEMENT_STATUSES = Arrays.stream(AgreementStatus.values()).map(Enum::name)
            .toList();

    public AgreementCreateCommand toCommand(BrokerageAgreementCreateRequest request) {
        return new AgreementCreateCommand(request.leadId(), request.unitId(), request.transactionType(),
                request.startDate(), request.endDate());
    }

    /**
     * The draft command of the request body; the bean constraints have already held.
     *
     * @throws AgreementRefusedException a fee type its place does not take, with the place's allowed values
     * @throws AgreementContentException a value outside its rule, with its path in the request
     */
    public AgreementDraftCommand toDraftCommand(String agreementId, BrokerageAgreementDraftRequest request) {
        BrokerageAgreementFeePolicyInput feeInput = request.feePolicy();
        checkFeeTypes(feeInput);
        PhotoConsent consent = new PhotoConsent(request.photoConsent(), request.exteriorPhotoConsent());
        BrokerageAgreementTermsInput input = request.terms();
        TermsDeposit deposit = within(TERMS, () -> deposit(input.deposit()));
        List<MandatoryFee> fees = fees(input.mandatoryFees());
        VersionTerms terms = within(TERMS, () -> new VersionTerms(
                input.monthlyRent() == null ? null : input.monthlyRent().amount(), deposit, input.minimumTermMonths(),
                input.paymentPeriodMonths(), fees));
        return new AgreementDraftCommand(agreementId, request.expectedDataVersion(), request.transactionType(),
                request.startDate(), request.endDate(), consent, terms, fee(feeInput));
    }

    /** The send command of the request body (E05-S4 spec S4-D2); the bean constraints have already held. */
    public AgreementSendCommand toSendCommand(String agreementId, BrokerageAgreementDraftSubmissionRequest request) {
        return new AgreementSendCommand(agreementId, request.expectedDataVersion());
    }

    /**
     * The owner's confirmation (E05-S5 spec S5-D5): the items in the order given; the bean constraints have already
     * held.
     *
     * @throws AgreementRefusedException an agreement named twice, on {@code versions}, before any read
     */
    public AgreementConfirmCommand toConfirmCommand(BrokerageAgreementConfirmationRequest request) {
        List<AgreementVersionInput> versions = request.versions().stream()
                .map(item -> new AgreementVersionInput(item.agreementId(), item.versionNo()))
                .toList();
        if (versions.stream().map(AgreementVersionInput::agreementId).distinct().count() != versions.size()) {
            throw AgreementRefusedException.invalid("versions", null);
        }
        return new AgreementConfirmCommand(request.currentPassword(), request.statementVersion(), versions);
    }

    /** The new draft command (E05-S5 spec S5-D10); the bean constraints have already held. */
    public AgreementOpenDraftCommand toOpenDraftCommand(String agreementId, BrokerageAgreementNewDraftRequest request) {
        return new AgreementOpenDraftCommand(agreementId, request.expectedDataVersion());
    }

    /** The owner's rejection (E05-S5 spec S5-D7); the reason as written, the use case trims and checks it. */
    public AgreementRejectCommand toRejectCommand(String agreementId, BrokerageAgreementRejectionRequest request) {
        return new AgreementRejectCommand(agreementId, request.versionNo(), request.reason());
    }

    /**
     * The activation (E05-S6 spec S6-D1; E05-S11 spec S11-D6); the values as sent, the call time included, the bean
     * constraints have already held: the use case decides which fields the version's basis takes, and trims and checks
     * them with its own clock reading.
     */
    public AgreementActivateCommand toActivateCommand(String agreementId, BrokerageAgreementActivationRequest request) {
        return new AgreementActivateCommand(agreementId, request.expectedDataVersion(), request.versionNo(),
                request.statementVersion(), request.documentNumber(), request.signedOn(),
                request.sunvibeSignatoryName(), request.sunvibeSignatoryTitle(), request.ownerCalledAt());
    }

    /**
     * The record of a signed paper (E05-S11 spec 4.1, S11-D4); the document's values and the items as sent, in their
     * order, the bean constraints have already held: the use case trims and checks the document with its own clock
     * reading. Checked here in the body's order, before any read: the document's type, exactly one of its names; an
     * annex never for a version 1 (an annex follows an agreement); no agreement named twice.
     *
     * @throws AgreementRefusedException on {@code document.type}, with the two allowed values for a missing or unknown
     *                                   type and none for an annex beside a version 1; or one
     *                                   {@code versions[i].agreementId} entry per item naming an agreement an earlier
     *                                   item names
     */
    public AgreementPaperRecordCommand toPaperRecordCommand(BrokerageAgreementPaperRecordRequest request) {
        BrokerageAgreementPaperDocumentInput document = request.document();
        PaperDocumentType type = closed(PaperDocumentType.values(), document.type(), DOCUMENT_TYPE);
        List<AgreementPaperItemInput> items = request.versions().stream()
                .map(item -> new AgreementPaperItemInput(item.agreementId(), item.versionNo(), item.expectedDataVersion()))
                .toList();
        // brokerage-agreement BR-10 (E05-S11 spec S11-D3): an annex changes an agreement, so the first version is
        // signed as the agreement itself
        if (type == PaperDocumentType.ANNEX && items.stream().anyMatch(item -> item.versionNo() == 1)) {
            throw AgreementRefusedException.invalid(DOCUMENT_TYPE, null);
        }
        Set<String> named = new HashSet<>();
        List<String> repeated = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            if (!named.add(items.get(index).agreementId())) {
                repeated.add("versions[" + index + "].agreementId");
            }
        }
        if (!repeated.isEmpty()) {
            throw AgreementRefusedException.invalidFields(repeated);
        }
        return new AgreementPaperRecordCommand(request.statementVersion(), type, document.number(), document.signedOn(),
                document.ownerSignatoryName(), document.sunvibeSignatoryName(), document.sunvibeSignatoryTitle(), items);
    }

    /**
     * The record that the owner did not sign (E05-S11 spec 4.2, S11-D5); a blank reason reads as none, any other as
     * written: the use case trims and checks it.
     */
    public AgreementNotSignedCommand toNotSignedCommand(String agreementId, BrokerageAgreementNotSignedRequest request) {
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason();
        return new AgreementNotSignedCommand(agreementId, request.expectedDataVersion(), request.versionNo(), reason);
    }

    /**
     * The refusal of an activation (E05-S6 spec S6-D4; E05-S11 spec S11-D7); the note as written, the use case trims and
     * checks it.
     *
     * @throws AgreementRefusedException a refusal type that is not one of the four, with the allowed values
     */
    public AgreementRefuseActivationCommand toRefuseActivationCommand(String agreementId,
                                                                      BrokerageAgreementActivationRefusalRequest request) {
        ActivationRefusalType type = ActivationRefusalType.of(request.reasonType())
                .orElseThrow(() -> AgreementRefusedException.invalid("reasonType", REFUSAL_TYPES));
        return new AgreementRefuseActivationCommand(agreementId, request.expectedDataVersion(), request.versionNo(),
                type, request.note());
    }

    /**
     * The suspension (E05-S8 spec 3.1); the note as sent, the use case trims and checks it.
     *
     * @throws AgreementRefusedException a reason type that is not one of the four, or none, with the allowed values
     */
    public AgreementSuspendCommand toSuspendCommand(String agreementId, BrokerageAgreementSuspensionRequest request) {
        SuspensionReasonType type = closed(SuspensionReasonType.values(), request.reasonType(), "reasonType");
        return new AgreementSuspendCommand(agreementId, type, request.note());
    }

    /** The release of a suspension (E05-S8 spec 3.2); the reason as sent, the use case trims and checks it. */
    public AgreementReleaseSuspensionCommand toReleaseSuspensionCommand(String agreementId,
                                                                        BrokerageAgreementSuspensionReleaseRequest request) {
        return new AgreementReleaseSuspensionCommand(agreementId, request.expectedDataVersion(), request.reason());
    }

    /**
     * The termination (E05-S8 spec 3.3, S8-D5), its fields checked by type in the spec's order: the type; a field of
     * another type; a missing required field (null counts as absent); then the codes' values. The date's bound and the
     * note's rules are the domain's, with the use case's clock reading.
     *
     * @throws AgreementRefusedException the first refused field, with the allowed values of a code
     */
    public AgreementTerminateCommand toTerminateCommand(String agreementId, BrokerageAgreementTerminationRequest request) {
        TerminationType type = closed(TerminationType.values(), request.type(), "type");
        boolean takesDate = type != TerminationType.SUNVIBE_TERMINATED;
        boolean takesChannel = type == TerminationType.OWNER_WITHDREW;
        boolean takesIntroduced = type == TerminationType.UNIT_LET;
        // brokerage-agreement BR-14 (E05-S8 spec S8-D5): each type takes its own fields and none of another type
        if (!takesDate && request.reportedOn() != null) {
            throw AgreementRefusedException.invalid("reportedOn", null);
        }
        if (!takesChannel && request.channel() != null) {
            throw AgreementRefusedException.invalid("channel", null);
        }
        if (!takesIntroduced && request.introducedBySunvibe() != null) {
            throw AgreementRefusedException.invalid("introducedBySunvibe", null);
        }
        if (takesDate && request.reportedOn() == null) {
            throw AgreementRefusedException.invalid("reportedOn", null);
        }
        if (takesChannel && request.channel() == null) {
            throw AgreementRefusedException.invalid("channel", null);
        }
        if (takesIntroduced && request.introducedBySunvibe() == null) {
            throw AgreementRefusedException.invalid("introducedBySunvibe", null);
        }
        // brokerage-agreement BR-16: Sunvibe's decision is recorded with its reason in words
        if (type == TerminationType.SUNVIBE_TERMINATED && request.note() == null) {
            throw AgreementRefusedException.invalid("note", null);
        }
        WithdrawalChannel channel = takesChannel
                ? closed(WithdrawalChannel.values(), request.channel(), "channel") : null;
        IntroducedBySunvibe introduced = takesIntroduced
                ? closed(IntroducedBySunvibe.values(), request.introducedBySunvibe(), "introducedBySunvibe") : null;
        return new AgreementTerminateCommand(agreementId, type, request.reportedOn(), channel, introduced,
                request.note());
    }

    /** The cancellation (E05-S8 spec 3.4); the bean constraints have already held. */
    public AgreementCancelCommand toCancelCommand(String agreementId, BrokerageAgreementCancellationRequest request) {
        return new AgreementCancelCommand(agreementId, request.expectedDataVersion());
    }

    /**
     * The photo permission withdrawal (E05-S9a spec 4.1, stage 3), its fields in the spec's order: the type, a missing
     * date, then the channel. The date's bounds and the source's rules are the domain's (stage 4), with the use case's
     * clock reading; the source is passed as sent.
     *
     * @throws AgreementRefusedException the first refused field, with the allowed values of a code
     */
    public AgreementRecordPhotoConsentWithdrawalCommand toPhotoConsentWithdrawalCommand(String agreementId,
            BrokerageAgreementPhotoConsentWithdrawalRequest request) {
        PhotoConsentWithdrawalType type = closed(PhotoConsentWithdrawalType.values(), request.type(), "type");
        if (request.reportedOn() == null) {
            throw AgreementRefusedException.invalid("reportedOn", null);
        }
        WithdrawalChannel channel = closed(WithdrawalChannel.values(), request.channel(), "channel");
        return new AgreementRecordPhotoConsentWithdrawalCommand(agreementId, type, request.reportedOn(), channel,
                request.source());
    }

    /**
     * The code of a closed list, exactly one of its names; any other value, or none, is refused on the field with the
     * names in their order (E05-S2 spec S2-D5), before any read, write or log line (plan E05S8-P17).
     */
    private static <E extends Enum<E>> E closed(E[] values, String codeOrNull, String field) {
        return Arrays.stream(values).filter(value -> value.name().equals(codeOrNull)).findFirst()
                .orElseThrow(() -> AgreementRefusedException.invalid(field,
                        Arrays.stream(values).map(Enum::name).toList()));
    }

    /**
     * The list's query parameters (E05-S7 spec S7-D13 (2)); repeats of a state keep one, no state is every state.
     *
     * @throws AgreementRefusedException on the first refused parameter in the order status, page, size: a state that is
     *                                   not exactly one of the seven codes, with those codes; a page outside 0..9999 or a
     *                                   size outside 1..50, without allowed values
     */
    public AgreementListQuery toListQuery(List<String> statusOrNull, boolean endsWithin30Days, int page, int size) {
        Set<AgreementStatus> statuses = EnumSet.noneOf(AgreementStatus.class);
        for (String code : statusOrNull == null ? List.<String>of() : statusOrNull) {
            if (code == null || !AGREEMENT_STATUSES.contains(code)) {
                throw AgreementRefusedException.invalid("status", AGREEMENT_STATUSES);
            }
            statuses.add(AgreementStatus.valueOf(code));
        }
        checkBounds(page, AgreementListQuery.MAX_PAGE, size, AgreementListQuery.MAX_SIZE);
        return new AgreementListQuery(statuses, endsWithin30Days, page, size);
    }

    /**
     * The history's query parameters (E05-S7 spec S7-D13 (2)), checked before any lookup, so a refusal is the same for
     * every agreement id; the id as given.
     *
     * @throws AgreementRefusedException a page outside 0..9999 or a size outside 1..100, page first, without allowed
     *                                   values
     */
    public AgreementHistoryQuery toHistoryQuery(String agreementId, int page, int size) {
        checkBounds(page, AgreementHistoryQuery.MAX_PAGE, size, AgreementHistoryQuery.MAX_SIZE);
        return new AgreementHistoryQuery(agreementId, page, size);
    }

    private static void checkBounds(int page, int maxPage, int size, int maxSize) {
        if (page < 0 || page > maxPage) {
            throw AgreementRefusedException.invalid("page", null);
        }
        if (size < 1 || size > maxSize) {
            throw AgreementRefusedException.invalid("size", null);
        }
    }

    /**
     * brokerage-agreement BR-7 (E05-S4 spec S4-D3): each present fee type must be one its place takes, known or unknown;
     * refused with the place's values, in their order, before any fee value is built.
     */
    private static void checkFeeTypes(BrokerageAgreementFeePolicyInput inputOrNull) {
        if (inputOrNull == null) {
            return;
        }
        if (inputOrNull.formula() != null && !FeeFormulaType.of(inputOrNull.formula().type())
                .map(FeeFormulaType::forFee).orElse(false)) {
            throw AgreementRefusedException.invalid(FEE_POLICY + "formula.type", FeeFormulaType.FEE_TYPES);
        }
        if (inputOrNull.renewal() != null && !FeeFormulaType.of(inputOrNull.renewal().type())
                .map(FeeFormulaType::forRenewal).orElse(false)) {
            throw AgreementRefusedException.invalid(FEE_POLICY + "renewal.type", FeeFormulaType.RENEWAL_TYPES);
        }
        if (inputOrNull.earlyLeaseEnd() != null && EarlyLeaseEndType.of(inputOrNull.earlyLeaseEnd().type()).isEmpty()) {
            throw AgreementRefusedException.invalid(FEE_POLICY + "earlyLeaseEnd.type", EarlyLeaseEndType.NAMES);
        }
    }

    /** The fee policy of the body, each part inside its request path; none for a body without one (spec S4-D1). */
    private static BrokerageFee fee(BrokerageAgreementFeePolicyInput inputOrNull) {
        if (inputOrNull == null) {
            return BrokerageFee.NONE;
        }
        FeeFormula formula = formula(FEE_POLICY + "formula.", inputOrNull.formula());
        FeeFormula renewal = formula(FEE_POLICY + "renewal.", inputOrNull.renewal());
        EarlyLeaseEndRefund early = inputOrNull.earlyLeaseEnd() == null ? null
                : within(FEE_POLICY + "earlyLeaseEnd.", () -> new EarlyLeaseEndRefund(
                        EarlyLeaseEndType.of(inputOrNull.earlyLeaseEnd().type()).orElse(null),
                        inputOrNull.earlyLeaseEnd().refundPercent(), inputOrNull.earlyLeaseEnd().withinMonths()));
        return within(FEE_POLICY, () -> new BrokerageFee(formula, inputOrNull.dueDays(), renewal, early,
                inputOrNull.protectionDays()));
    }

    private static FeeFormula formula(String prefix, BrokerageAgreementFeeFormulaInput inputOrNull) {
        if (inputOrNull == null) {
            return null;
        }
        List<FeeTier> tiers = null;
        if (inputOrNull.tiers() != null) {
            tiers = new ArrayList<>();
            for (int index = 0; index < inputOrNull.tiers().size(); index++) {
                BrokerageAgreementFeeTierInput tier = inputOrNull.tiers().get(index);
                tiers.add(within(prefix + "tiers[" + index + "].", () -> new FeeTier(tier.fromMonths(),
                        tier.percent())));
            }
        }
        List<FeeTier> built = tiers;
        FeeFormula formula = within(prefix, () -> FeeFormula.of(FeeFormulaType.of(inputOrNull.type()).orElse(null),
                built, inputOrNull.amount(), inputOrNull.freeReason()));
        // ADR-006: an amount is whole VND and says so; a currency beside no amount stores nothing
        if (inputOrNull.amount() != null && inputOrNull.currency() == null) {
            throw new AgreementContentException(prefix + "currency");
        }
        return formula;
    }

    private static TermsDeposit deposit(BrokerageAgreementDepositInput input) {
        if (input == null) {
            return null;
        }
        TermsDeposit deposit = new TermsDeposit(DepositBasis.of(input.basis()).orElse(null), input.months(),
                input.amount());
        // ADR-006: an amount is whole VND and says so; a currency beside no amount stores nothing
        if (input.amount() != null && input.currency() == null) {
            throw new AgreementContentException("deposit.currency");
        }
        return deposit;
    }

    private static List<MandatoryFee> fees(List<BrokerageAgreementFeeInput> inputs) {
        if (inputs == null) {
            return null;
        }
        List<MandatoryFee> fees = new ArrayList<>();
        for (int index = 0; index < inputs.size(); index++) {
            BrokerageAgreementFeeInput input = inputs.get(index);
            fees.add(within(TERMS + "mandatoryFees[" + index + "].", () -> fee(input)));
        }
        return fees;
    }

    private static MandatoryFee fee(BrokerageAgreementFeeInput input) {
        MandatoryFee fee = new MandatoryFee(input.name(), FeeBasis.of(input.basis()).orElse(null), input.amount(),
                ChargeUnit.of(input.chargeUnit()).orElse(null));
        if (input.amount() != null && input.currency() == null) {
            throw new AgreementContentException("currency");
        }
        return fee;
    }

    /** The value, its refusal's field path placed inside {@code prefix}. */
    private static <T> T within(String prefix, Supplier<T> value) {
        try {
            return value.get();
        } catch (AgreementContentException refused) {
            throw refused.within(prefix);
        }
    }
}
