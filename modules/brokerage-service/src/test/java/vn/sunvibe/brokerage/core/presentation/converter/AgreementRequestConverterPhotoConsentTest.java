package vn.sunvibe.brokerage.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.application.command.AgreementRecordPhotoConsentWithdrawalCommand;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Entry;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Reason;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPhotoConsentWithdrawalRequest;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The recorded photo permission withdrawal to its command (brokerage-agreement US-7 AC-1, BR-17; E05-S9b spec 4.1
 * stage 3, S9b-D16): the closed codes with their allowed values, the first refused field in the spec's order, and the
 * date and the source passed as sent for the domain to check.
 */
class AgreementRequestConverterPhotoConsentTest {

    private static final String AGREEMENT = "01JAGREEMENT00000000000001";
    private static final LocalDate DAY = LocalDate.parse("2026-12-20");
    private static final List<String> TYPES = List.of("INTERIOR", "EXTERIOR", "BOTH");
    private static final List<String> CHANNELS = List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER");

    private final AgreementRequestConverter converter = new AgreementRequestConverter();

    @Test
    void toCommand_validBody_enumsDateAndSourceAsSent() {
        assertEquals(new AgreementRecordPhotoConsentWithdrawalCommand(AGREEMENT, PhotoConsentWithdrawalType.EXTERIOR, DAY,
                        WithdrawalChannel.MESSAGE, "  The owner's brother.  "),
                converter.toPhotoConsentWithdrawalCommand(AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(
                        "EXTERIOR", DAY, "MESSAGE", "  The owner's brother.  ")));
        // the date's bound and the source's rules are the domain's: neither is refused here
        assertEquals(new AgreementRecordPhotoConsentWithdrawalCommand(AGREEMENT, PhotoConsentWithdrawalType.BOTH,
                        LocalDate.parse("1999-12-31"), WithdrawalChannel.OTHER, null),
                converter.toPhotoConsentWithdrawalCommand(AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(
                        "BOTH", LocalDate.parse("1999-12-31"), "OTHER", null)));
    }

    /** Stage 3: the type, then a missing date, then the channel; the codes answer their allowed values. */
    @Test
    void toCommand_missingOrUnknownValue_firstFieldInOrder() {
        for (String bad : new String[]{"interior", "ALL", "", null}) {
            assertRefused(new Entry("type", TYPES), bad, null, null);
            assertRefused(new Entry("type", TYPES), bad, DAY, "PHONE_CALL");
        }
        assertRefused(new Entry("reportedOn", null), "BOTH", null, null);
        assertRefused(new Entry("reportedOn", null), "BOTH", null, "LETTER");
        for (String bad : new String[]{"phone_call", "LETTER", "", null}) {
            assertRefused(new Entry("channel", CHANNELS), "BOTH", DAY, bad);
        }
    }

    /** brokerage-agreement BR-17, SV-366: nothing the caller sent, an unknown code included, stands in the text. */
    @Test
    void requestToString_hidden() {
        assertEquals("BrokerageAgreementPhotoConsentWithdrawalRequest[hidden]",
                new BrokerageAgreementPhotoConsentWithdrawalRequest("INTERIOR", DAY, "PHONE_CALL", "The owner.").toString());
    }

    private void assertRefused(Entry expected, String type, LocalDate reportedOn, String channel) {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> converter.toPhotoConsentWithdrawalCommand(AGREEMENT,
                        new BrokerageAgreementPhotoConsentWithdrawalRequest(type, reportedOn, channel, null)));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(expected), refused.entries());
    }
}
