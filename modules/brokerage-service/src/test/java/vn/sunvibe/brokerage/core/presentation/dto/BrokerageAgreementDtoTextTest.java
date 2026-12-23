package vn.sunvibe.brokerage.core.presentation.dto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.brokerage.core.application.command.AgreementCreateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementDraftCommand;
import vn.sunvibe.brokerage.core.application.query.AgreementHistoryEntryView;
import vn.sunvibe.brokerage.core.application.query.AgreementHistoryView;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementActorType;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementActivationRefusalRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementCreateRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementDepositInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementDraftRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementEarlyLeaseEndInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeFormulaInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeePolicyInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementFeeTierInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperDocumentInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementRentInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementSuspensionRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementTerminationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementTermsInput;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementDepositResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementEarlyLeaseEndResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementFeeFormulaResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementFeePolicyResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementFeeResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementFeeTierResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementHistoryEntryResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementHistoryResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementOwnerItemResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementOwnerListResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementRentResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementSurveyTermsResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementTermsResponse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * brokerage-agreement BR-17: the owner's data, the unpublished rent terms and the fee policy stay out of every log line,
 * so the text of a request or an answer holds none of them, nor a staff member's name. Each value below is found nowhere
 * else in the texts.
 */
class BrokerageAgreementDtoTextTest {

    private static final long AMOUNT = 7_654_321L;
    private static final int COUNT = 97;
    private static final String TEXT = "Secret text";
    private static final Instant AT = Instant.parse("2026-12-01T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Test
    void ownerItem_toString_withoutUnitAndPlace() {
        BrokerageAgreementOwnerItemResponse item = new BrokerageAgreementOwnerItemResponse("01JAGREEMENT", "ACTIVE",
                "LONG_TERM_RENT", "P-1204", "Floor 12", "9 Tran Phu", "Ward Hai Chau", List.of(), null);

        for (Object holder : List.of(item, new BrokerageAgreementOwnerListResponse(List.of(item), false))) {
            assertHides(holder, "P-1204", "Floor 12", "Tran Phu", "Hai Chau");
        }
    }

    @Test
    void termsInput_toString_withoutTerms() {
        BrokerageAgreementRentInput rent = new BrokerageAgreementRentInput(AMOUNT, "VND", "MONTH");
        BrokerageAgreementDepositInput deposit = new BrokerageAgreementDepositInput("AMOUNT", COUNT, AMOUNT, "VND");
        BrokerageAgreementFeeInput fee = new BrokerageAgreementFeeInput(TEXT, "AMOUNT", AMOUNT, "VND", "PER_MONTH");
        BrokerageAgreementTermsInput terms = new BrokerageAgreementTermsInput(rent, deposit, COUNT, COUNT, List.of(fee));

        assertAllHideTerms(rent, deposit, fee, terms, draft(terms, null));
    }

    @Test
    void feePolicyInput_toString_withoutPolicy() {
        BrokerageAgreementFeeTierInput tier = new BrokerageAgreementFeeTierInput(COUNT, COUNT);
        BrokerageAgreementFeeFormulaInput formula =
                new BrokerageAgreementFeeFormulaInput(TEXT, List.of(tier), AMOUNT, "VND", TEXT);
        BrokerageAgreementEarlyLeaseEndInput early = new BrokerageAgreementEarlyLeaseEndInput(TEXT, COUNT, COUNT);
        BrokerageAgreementFeePolicyInput policy =
                new BrokerageAgreementFeePolicyInput(formula, COUNT, formula, early, COUNT);

        assertAllHideTerms(tier, formula, early, policy, draft(null, policy));
    }

    @Test
    void termsResponse_toString_withoutTerms() {
        BrokerageAgreementRentResponse rent = new BrokerageAgreementRentResponse(AMOUNT, "VND", "MONTH");
        BrokerageAgreementDepositResponse deposit =
                new BrokerageAgreementDepositResponse("AMOUNT", COUNT, AMOUNT, "VND");
        BrokerageAgreementFeeResponse fee =
                new BrokerageAgreementFeeResponse(TEXT, "AMOUNT", AMOUNT, "VND", "PER_MONTH");
        BrokerageAgreementTermsResponse terms =
                new BrokerageAgreementTermsResponse(rent, deposit, COUNT, COUNT, List.of(fee));

        assertAllHideTerms(rent, deposit, fee, terms, new BrokerageAgreementSurveyTermsResponse(terms, List.of()));
    }

    @Test
    void feePolicyResponse_toString_withoutPolicy() {
        BrokerageAgreementFeeTierResponse tier = new BrokerageAgreementFeeTierResponse(COUNT, COUNT);
        BrokerageAgreementFeeFormulaResponse formula =
                new BrokerageAgreementFeeFormulaResponse("FREE", List.of(tier), AMOUNT, "VND", TEXT);
        BrokerageAgreementEarlyLeaseEndResponse early =
                new BrokerageAgreementEarlyLeaseEndResponse("PARTIAL_REFUND", COUNT, COUNT);
        BrokerageAgreementFeePolicyResponse policy = new BrokerageAgreementFeePolicyResponse("OWNER", "LEASE_SIGNED",
                formula, COUNT, formula, early, COUNT);

        assertAllHideTerms(tier, formula, early, policy);
    }

    @Test
    void history_toString_withoutStaffName() {
        AgreementHistoryEntryView view = new AgreementHistoryEntryView("CREATED", 1, AgreementActorType.STAFF, TEXT, AT);
        BrokerageAgreementHistoryEntryResponse entry =
                new BrokerageAgreementHistoryEntryResponse("CREATED", 1, "STAFF", TEXT, AT);

        for (Object holder : List.of(view, new AgreementHistoryView(List.of(view), 0, 20, 1), entry,
                new BrokerageAgreementHistoryResponse(List.of(entry), 0, 20, 1))) {
            assertHides(holder, TEXT);
        }
    }

    /** SV-366 (3): these codes have no length limit before the converter refuses an unknown one, so none is printed. */
    @Test
    void requestWithAnUnknownCode_toString_withoutTheCallersText() {
        assertHides(new BrokerageAgreementPaperDocumentInput(TEXT, "1", DAY, "A", "B", "C"), TEXT);
        assertHides(new BrokerageAgreementActivationRefusalRequest(1L, 1, TEXT, null), TEXT);
        assertHides(new BrokerageAgreementSuspensionRequest(TEXT, null), TEXT);
        assertHides(new BrokerageAgreementTerminationRequest(TEXT, null, null, null, null), TEXT);
        assertHides(new BrokerageAgreementCreateRequest("01JLEAD", "01JUNIT", TEXT, DAY, DAY), TEXT);
        assertHides(new AgreementCreateCommand("01JLEAD", "01JUNIT", TEXT, DAY, DAY), TEXT);
        assertHides(new BrokerageAgreementDraftRequest(1L, TEXT, DAY, DAY, null, null, null, null), TEXT);
        assertHides(new AgreementDraftCommand("01JAGREEMENT", 1L, TEXT, DAY, DAY, PhotoConsent.NONE, VersionTerms.NONE,
                BrokerageFee.NONE), TEXT);
    }

    @Test
    void draftRequest_toString_dataVersionOnly() {
        assertEquals("BrokerageAgreementDraftRequest[dataVersion=1]", draft(null, null).toString());
    }

    private static BrokerageAgreementDraftRequest draft(BrokerageAgreementTermsInput terms,
                                                        BrokerageAgreementFeePolicyInput policy) {
        return new BrokerageAgreementDraftRequest(1L, "LONG_TERM_RENT", DAY, DAY, true, true, terms, policy);
    }

    private static void assertAllHideTerms(Object... holders) {
        assertAll(Stream.of(holders).map(holder -> (Executable) () ->
                assertHides(holder, String.valueOf(AMOUNT), String.valueOf(COUNT), TEXT)));
    }

    private static void assertHides(Object holder, String... values) {
        String text = holder.toString();
        for (String value : values) {
            assertFalse(text.contains(value), text);
        }
    }
}
