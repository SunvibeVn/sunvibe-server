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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The detail's photo permission withdrawals as codes and plain values (brokerage-agreement E05-S9a spec S9a-D8; BR-17):
 * each record's five fields in the view's order, whether older ones exist and the viewer's hint; no user id.
 */
class AgreementResponseConverterPhotoConsentTest {

    private static final String AGREEMENT = "01JAGREEMENT00000000000001";
    private static final Instant CREATED = Instant.parse("2026-11-20T03:15:00Z");

    private final AgreementResponseConverter converter = new AgreementResponseConverter();

    @Test
    void toDetail_photoConsentWithdrawals_fiveFieldsNewestFirst() {
        List<PhotoConsentWithdrawalView> records = List.of(
                new PhotoConsentWithdrawalView(PhotoConsentWithdrawalType.BOTH, LocalDate.parse("2026-12-02"),
                        WithdrawalChannel.EMAIL, "An email.", CREATED.plusSeconds(120)),
                new PhotoConsentWithdrawalView(PhotoConsentWithdrawalType.INTERIOR, LocalDate.parse("2026-12-01"),
                        WithdrawalChannel.PHONE_CALL, "A call.", CREATED.plusSeconds(60)));

        BrokerageAgreementDetailResponse detail = converter.toDetail(view(records, true, true));

        assertEquals(List.of(
                new BrokerageAgreementPhotoConsentWithdrawalResponse("BOTH", LocalDate.parse("2026-12-02"), "EMAIL",
                        "An email.", CREATED.plusSeconds(120)),
                new BrokerageAgreementPhotoConsentWithdrawalResponse("INTERIOR", LocalDate.parse("2026-12-01"),
                        "PHONE_CALL", "A call.", CREATED.plusSeconds(60))), detail.photoConsentWithdrawals());
        assertTrue(detail.morePhotoConsentWithdrawals());
        assertTrue(detail.viewerMayRecordPhotoConsentWithdrawal());
        assertEquals(List.of("channel", "recordedAt", "reportedOn", "source", "type"),
                java.util.Arrays.stream(BrokerageAgreementPhotoConsentWithdrawalResponse.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).sorted().toList());

        BrokerageAgreementDetailResponse none = converter.toDetail(view(List.of(), false, false));
        assertEquals(List.of(), none.photoConsentWithdrawals());
        assertFalse(none.morePhotoConsentWithdrawals());
        assertFalse(none.viewerMayRecordPhotoConsentWithdrawal());
    }

    /** brokerage-agreement BR-17: the response's text names the type only. */
    @Test
    void photoConsentWithdrawalResponse_toString_namesTheTypeOnly() {
        String text = new BrokerageAgreementPhotoConsentWithdrawalResponse("INTERIOR", LocalDate.parse("2026-12-01"),
                "PHONE_CALL", "Secret source", CREATED).toString();

        assertEquals("BrokerageAgreementPhotoConsentWithdrawalResponse[INTERIOR]", text);
        assertFalse(text.contains("2026-12-01"), text);
        assertFalse(text.contains("PHONE_CALL"), text);
        assertFalse(text.contains("Secret"), text);
    }

    private static AgreementDetailView view(List<PhotoConsentWithdrawalView> records, boolean more, boolean mayRecord) {
        return new AgreementDetailView(AGREEMENT, AgreementStatus.ACTIVE, TransactionType.LONG_TERM_RENT, "U1", "P101",
                "L1", CREATED, List.of(), 3L, false, new AdvertisingRightView("U1", AGREEMENT, false, false,
                List.of("BASIS"), null, null, false, false, null, null, null, null), false, null, null, null,
                List.of(), false, List.of(), null, records, more, mayRecord);
    }
}
