package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What a checker reads before calling or meeting the landlord (property-create paper-owner spec 7.2). It speaks of one
 * evidence: the one the checker named, or the one that waits, else the latest acceptance, which can only be cancelled. The
 * lead's phone is never here.
 *
 * @param version        the version of the intake this evidence stands on, which a command about it sends back
 * @param nameAfterCheck the name the checker compares with the paper
 */
public record PaperCheckContext(
        String proofId, long version, long landlordVersion,
        @Schema(description = "The version of the questions to ask; an acceptance sends it back") String questionVersion,
        @Schema(description = "True for an acceptance, which can only be cancelled; false for evidence that waits") boolean accepted,
        @Schema(description = "False: the evidence stands on an earlier intake of the lead and can only be refused or cancelled")
        boolean onCurrentIntake,
        boolean gateReady,
        @Schema(description = "True: the landlord's contact waits for a check of its own, which comes first") boolean recheckDue,
        @Schema(description = "True: the landlord stopped everything after this evidence was recorded, so it can only be refused"
                + " or cancelled, and the landlord's paper is recorded again") boolean stopped,
        @Schema(nullable = true, description = "A call or a meeting counts only when it came after this time, the last stop of the"
                + " lead's home, of the lead or of everything the landlord has; null when nothing ever stopped")
        Instant earliestContactAfter,
        @Schema(nullable = true, description = "The last stop on any home of the landlord, for a lead without a result: linked to"
                + " such a home, it needs a call or a meeting after that stop too. Null with a result or without such a stop")
        Instant latestStopOnAnyHome,
        @Schema(nullable = true, description = "When an account last withdrew its own confirmation on this lead")
        Instant accountWithdrawnAt,
        @Schema(description = "The withdrawals that staff recorded on this lead") LandlordWithdrawalsView.Entries withdrawals,
        @Schema(description = "True: the landlord has stopped everything at least once") boolean landlordStoppedBefore,
        @Schema(description = "A hint: this caller has used their one counting refusal on this lead") boolean countingRefusalUsed,
        @Schema(description = "A hint: an acceptance would refuse the landlord's stored phone") boolean storedPhoneNotAccepted,
        @Schema(description = "True: a manager said that the lead's landlord is the person of this record, so a typed number that"
                + " differs does not hold the acceptance; a call has to reach the stored phone") boolean boundByAnswer,
        @Schema(allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"}) String documentType,
        LocalDate documentDate, String fileReference, Instant recordedAt,
        @Schema(nullable = true, description = "Null once it is no longer kept") String typedName,
        @Schema(nullable = true, description = "Null once it is no longer kept") String typedPhone,
        @Schema(description = "True: the landlord's record was accepted before, so its name stands and is not taken from the paper")
        boolean recordInUse,
        @Schema(nullable = true) String storedName,
        @Schema(nullable = true, description = "Null after the landlord's record gave up its phone") String storedPhone,
        boolean nameDiffers, boolean phoneDiffers,
        @Schema(nullable = true) String pendingName,
        @Schema(nullable = true) String pendingPhone,
        @Schema(nullable = true, description = "The name to compare with the paper: the stored one of a record in use, else the"
                + " typed one") String nameAfterCheck,
        @Schema(description = "The landlord's stored phone is the lead's phone") boolean sameAsLeadPhone,
        @Schema(description = "The lead's phone may serve as the independent number when the landlord sent the lead")
        boolean leadPhoneUsable,
        @Schema(nullable = true, description = "Only when the lead's phone never counts. NO_EARLIER_EVIDENCE is for a check of the"
                + " contact alone",
                allowableValues = {"NO_ANSWER", "STAFF_PHONE", "STAFF_SENT_LEAD", "DROPPED", "NO_EARLIER_EVIDENCE"})
        String leadPhoneReason,
        @Schema(description = "The stopped homes that an acceptance has to speak of") Return returnAfterWithdrawal,
        @Schema(description = "The lead's other evidence that waits or was accepted and not cancelled; proofId of the query shows it")
        List<Evidence> otherEvidence,
        Signals signals, List<Refusal> refusals) {

    /**
     * @param recordProofs                  the live evidence of this landlord, on any lead
     * @param recordRefusals                the refused evidence of this landlord, all time
     * @param recorderProofs                the evidence of this landlord that this evidence's recorder recorded
     * @param recorderRefusals              every refused evidence of that recorder
     * @param otherOpenLeadsOfPhone         the other open leads of the lead's phone that the caller can see
     * @param otherOwnersOnPhone            those whose live proof or result names another owner
     * @param evidencesOnLead               how often evidence was recorded on this lead
     * @param numbersOnLead                 how many different landlord's phones that evidence had
     * @param staffPhonesRefusedOnLead      how often a phone that somebody gave on this lead was refused as a staff phone
     * @param discardedRecordsWithPhone     records nobody used that had this landlord's phone
     * @param otherIntakesWithFileReference other intakes with evidence of the same paper file
     */
    @Schema(name = "PaperCheckSignals")
    public record Signals(long recordProofs, long recordRefusals, long recorderProofs, long recorderRefusals,
                          long otherOpenLeadsOfPhone, long otherOwnersOnPhone, long evidencesOnLead, long numbersOnLead,
                          long staffPhonesRefusedOnLead, long discardedRecordsWithPhone, long otherIntakesWithFileReference) {
    }

    /** What a landlord who comes back is asked about; without a stopped home it is nothing. */
    @Schema(name = "PaperCheckReturn")
    public record Return(
            @Schema(description = "True: the home of this lead's result is stopped, and an acceptance needs stillWantsAdvertising")
            boolean ownHome,
            @Schema(description = "On a lead without a result: the landlord's stopped homes, by code; an acceptance names the one"
                    + " that the paper is for, with stillWantsAdvertising, or none") List<String> stoppedPropertyCodes) {
    }

    /** Evidence beside the one that is shown; it names nobody. */
    @Schema(name = "PaperCheckEvidence")
    public record Evidence(
            String proofId,
            @Schema(description = "True for an acceptance, which can only be cancelled; false for evidence that waits")
            boolean accepted,
            boolean onCurrentIntake) {
    }

    /** An earlier refusal on this lead. */
    @Schema(name = "PaperCheckRefusal")
    public record Refusal(
            Instant checkedAt,
            @Schema(nullable = true, description = "Null for the refusal of an account's confirmation",
                    allowableValues = {"DOCUMENT_MISMATCH", "LANDLORD_DENIED", "OTHER_PERSON", "OTHER", "DOCUMENT_MISSING",
                            "OUT_OF_SCOPE", "PHONE_OUTDATED"}) String reason,
            @Schema(nullable = true, description = "Who sent the lead by the landlord's word; null for an account's confirmation",
                    allowableValues = {"LANDLORD", "OTHER_NOT_STAFF", "STAFF", "NOT_ASKED"}) String leadSentBy,
            String basis) {

        @Override
        public String toString() {
            return "Refusal[]";
        }
    }

    /** The id only: the rest is the landlord's or a checker's note. */
    @Override
    public String toString() {
        return "PaperCheckContext[" + proofId + "]";
    }
}
