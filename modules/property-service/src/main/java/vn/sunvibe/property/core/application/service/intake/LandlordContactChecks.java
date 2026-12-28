package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.command.LandlordContactCheckCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.ContactCheckOutcome;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.CheckInput;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether what a checker states is a whole check of a landlord's contact (property-create paper-owner spec 4.6, 7.1;
 * property-create BR-26, BR-29). It runs in its caller's transaction, once the record is held.
 */
@Component
@RequiredArgsConstructor
class LandlordContactChecks {

    private final IntakeEvaluator evaluator;
    private final LandlordRecordChecks records;
    private final LandlordStopChecks stops;

    /** A whole check needs each field but the numbers, which a meeting has none of; that staff sent the lead stands alone. */
    static void requireFieldsOf(LandlordContactCheckCommand command) {
        Map<String, Object> ofACheck = new LinkedHashMap<>();
        ofACheck.put("method", command.methodOrNull());
        ofACheck.put("contactedAt", command.contactedAtOrNull());
        ofACheck.put("numbersUsed", command.numbersUsedOrNull());
        ofACheck.put("leadSentBy", command.leadSentByOrNull());
        ofACheck.put("nameMatchesPaper", command.nameMatchesPaperOrNull());
        ofACheck.put("questionVersion", command.questionVersionOrNull());
        boolean whole = command.outcome() != ContactCheckOutcome.STAFF_SENT_LEAD;
        if (whole) {
            ofACheck.remove("numbersUsed");
        }
        List<String> wrong = ofACheck.entrySet().stream().filter(field -> whole == (field.getValue() == null))
                .map(Map.Entry::getKey).toList();
        if (!wrong.isEmpty()) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, wrong);
        }
    }

    /**
     * The check as it is stored.
     *
     * @param waiting the locked record, whose contact waits
     * @param after   the same as this check would leave it: its phone is the number of the landlord (spec 4.6)
     * @throws IntakeRefusedException PAPER_CHECK_INCOMPLETE with the fields that keep it from being enough
     */
    ContactCheck requireEnough(IntakeLead lead, LandlordParty waiting, LandlordParty after, CheckInput input, Instant now) {
        Instant earliestAfterOrNull = stops.earliestAfterForRecheck(evaluator.read(lead, now), waiting.getId()).orElse(null);
        LandlordRecordChecks.requireEnough(input, records.leadPhoneForRecheck(lead.leadId(), waiting, after), now,
                earliestAfterOrNull, List.of());
        return LandlordRecordChecks.asStored(input);
    }
}
