package vn.sunvibe.brokerage.core.presentation.converter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The photo permission withdrawal request to its command (brokerage-agreement E05-S9a spec 4.1, stage 3; plan S9a-P4):
 * the type, then a missing date, then the channel, each closed code refused with its allowed values and without the
 * value sent; the source passed as sent for the domain to trim and check (stage 4).
 */
class AgreementRequestConverterPhotoConsentTest {

    private static final String AGREEMENT = "01JAGREEMENT00000000000001";
    private static final LocalDate DAY = LocalDate.parse("2026-12-01");
    private static final List<String> TYPES = List.of("INTERIOR", "EXTERIOR", "BOTH");
    private static final List<String> CHANNELS = List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER");

    private final AgreementRequestConverter converter = new AgreementRequestConverter();

    @Test
    void toPhotoConsentWithdrawalCommand_stageThree_typeThenDateThenChannel() {
        for (String bad : new String[]{"INSIDE-PHOTOS", "interior", "", null}) {
            AgreementRefusedException refused = refused(() -> converter.toPhotoConsentWithdrawalCommand(AGREEMENT,
                    new BrokerageAgreementPhotoConsentWithdrawalRequest(bad, DAY, "PHONE_CALL", "The owner called.")));

            assertEquals(Reason.VALIDATION_FAILED, refused.reason(), String.valueOf(bad));
            assertEquals(List.of(new Entry("type", TYPES)), refused.entries(), String.valueOf(bad));
            assertFalse(String.valueOf(refused.getMessage()).contains("INSIDE-PHOTOS"), String.valueOf(bad));
            assertFalse(String.valueOf(refused.entries()).contains("INSIDE-PHOTOS"), String.valueOf(bad));
        }
        assertEquals(List.of(new Entry("reportedOn", null)), refused(() -> converter.toPhotoConsentWithdrawalCommand(
                AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest("EXTERIOR", null, "PHONE_CALL",
                        "The owner called."))).entries());
        for (String bad : new String[]{"LETTER-BY-POST", "email", "", null}) {
            AgreementRefusedException refused = refused(() -> converter.toPhotoConsentWithdrawalCommand(AGREEMENT,
                    new BrokerageAgreementPhotoConsentWithdrawalRequest("BOTH", DAY, bad, "The owner called.")));

            assertEquals(List.of(new Entry("channel", CHANNELS)), refused.entries(), String.valueOf(bad));
            assertFalse(String.valueOf(refused.getMessage()).contains("LETTER-BY-POST"), String.valueOf(bad));
        }
        // the order inside stage 3: the type first, then the date, then the channel
        assertEquals(List.of(new Entry("type", TYPES)), refused(() -> converter.toPhotoConsentWithdrawalCommand(
                AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(null, DAY, null, "A source."))).entries());
        assertEquals(List.of(new Entry("type", TYPES)), refused(() -> converter.toPhotoConsentWithdrawalCommand(
                AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(null, null, null, null))).entries());
        assertEquals(List.of(new Entry("reportedOn", null)), refused(() -> converter.toPhotoConsentWithdrawalCommand(
                AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest("INTERIOR", null, "LETTER", null)))
                .entries());
    }

    /** Stage 4 is the domain's: the converter passes the date and the source as sent, whatever they hold. */
    @Test
    void toPhotoConsentWithdrawalCommand_valid_enumsParsedSourceAsSent() {
        assertEquals(new AgreementRecordPhotoConsentWithdrawalCommand(AGREEMENT, PhotoConsentWithdrawalType.INTERIOR, DAY,
                        WithdrawalChannel.PHONE_CALL, "  The owner called. "),
                converter.toPhotoConsentWithdrawalCommand(AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(
                        "INTERIOR", DAY, "PHONE_CALL", "  The owner called. ")));
        LocalDate early = LocalDate.parse("1999-12-31");
        assertEquals(new AgreementRecordPhotoConsentWithdrawalCommand(AGREEMENT, PhotoConsentWithdrawalType.BOTH, early,
                        WithdrawalChannel.OTHER, null),
                converter.toPhotoConsentWithdrawalCommand(AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(
                        "BOTH", early, "OTHER", null)));
        assertEquals(new AgreementRecordPhotoConsentWithdrawalCommand(AGREEMENT, PhotoConsentWithdrawalType.EXTERIOR, DAY,
                        WithdrawalChannel.IN_PERSON, " "),
                converter.toPhotoConsentWithdrawalCommand(AGREEMENT, new BrokerageAgreementPhotoConsentWithdrawalRequest(
                        "EXTERIOR", DAY, "IN_PERSON", " ")));
    }

    /** brokerage-agreement BR-17: the date, the channel and the source stay out of every log line. */
    @Test
    void request_toString_namesTheTypeOnly() {
        String request = new BrokerageAgreementPhotoConsentWithdrawalRequest("EXTERIOR", DAY, "MESSAGE",
                "Secret source").toString();

        assertEquals("BrokerageAgreementPhotoConsentWithdrawalRequest[EXTERIOR]", request);
        assertFalse(request.contains("Secret"), request);
        assertFalse(request.contains("2026-12-01"), request);
        assertFalse(request.contains("MESSAGE"), request);
    }

    private static AgreementRefusedException refused(Executable call) {
        return assertThrows(AgreementRefusedException.class, call);
    }
}
