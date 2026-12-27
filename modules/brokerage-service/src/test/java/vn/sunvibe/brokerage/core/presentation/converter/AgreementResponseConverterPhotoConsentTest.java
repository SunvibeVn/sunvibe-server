package vn.sunvibe.brokerage.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView.PhotoConsentWithdrawalView;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementDetailResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementPhotoConsentWithdrawalResponse;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The detail's photo permission withdrawals as codes and plain values (brokerage-agreement US-7 AC-4, BR-17; E05-S9b
 * spec S9b-D8, 4.2, PP-2): the records in their order and without a user id, whether older ones exist, the hint, and no
 * private value in a text.
 */
class AgreementResponseConverterPhotoConsentTest {

    private static final Instant RECORDED = Instant.parse("2026-12-20T03:15:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-12-19");
    private static final PhotoConsentWithdrawalView NEWER = new PhotoConsentWithdrawalView(
            PhotoConsentWithdrawalType.INTERIOR, DAY, WithdrawalChannel.PHONE_CALL, "The owner called.", RECORDED);
    private static final PhotoConsentWithdrawalView OLDER = new PhotoConsentWithdrawalView(
            PhotoConsentWithdrawalType.BOTH, DAY.minusDays(1), WithdrawalChannel.EMAIL, "The owner wrote.",
            RECORDED.minusSeconds(60));

    private final AgreementResponseConverter converter = new AgreementResponseConverter();

    @Test
    void detail_records_fieldsWithoutAUserId() {
        BrokerageAgreementDetailResponse detail = converter.toDetail(view(List.of(NEWER, OLDER), true, false));

        assertEquals(List.of(new BrokerageAgreementPhotoConsentWithdrawalResponse("INTERIOR", DAY, "PHONE_CALL",
                        "The owner called.", RECORDED),
                new BrokerageAgreementPhotoConsentWithdrawalResponse("BOTH", DAY.minusDays(1), "EMAIL",
                        "The owner wrote.", RECORDED.minusSeconds(60))), detail.photoConsentWithdrawals());
        assertTrue(detail.morePhotoConsentWithdrawals());
        assertFalse(detail.viewerMayRecordPhotoConsentWithdrawal());
        assertEquals(List.of("type", "reportedOn", "channel", "source", "recordedAt"),
                Arrays.stream(BrokerageAgreementPhotoConsentWithdrawalResponse.class.getRecordComponents())
                        .map(RecordComponent::getName).toList());

        BrokerageAgreementDetailResponse none = converter.toDetail(view(List.of(), false, true));
        assertEquals(List.of(), none.photoConsentWithdrawals());
        assertFalse(none.morePhotoConsentWithdrawals());
        assertTrue(none.viewerMayRecordPhotoConsentWithdrawal());
    }

    /** brokerage-agreement BR-17: a text names the type only. */
    @Test
    void viewAndResponse_toString_withoutPrivateValues() {
        assertEquals("PhotoConsentWithdrawalView[INTERIOR]", NEWER.toString());
        assertEquals("BrokerageAgreementPhotoConsentWithdrawalResponse[INTERIOR]",
                new BrokerageAgreementPhotoConsentWithdrawalResponse("INTERIOR", DAY, "PHONE_CALL", "The owner called.",
                        RECORDED).toString());
    }

    private static AgreementDetailView view(List<PhotoConsentWithdrawalView> records, boolean more, boolean mayRecord) {
        return new AgreementDetailView("01JAGREEMENT00000000000001", AgreementStatus.ACTIVE,
                TransactionType.LONG_TERM_RENT, "U1", "P101", "L1", RECORDED, List.of(), 3L, false,
                new AdvertisingRightView("U1", "01JAGREEMENT00000000000001", false, false, List.of("BASIS"), null, null,
                        false, false, null, null, null, null), false, null, null, null, List.of(), false, List.of(), null,
                records, more, mayRecord);
    }
}
