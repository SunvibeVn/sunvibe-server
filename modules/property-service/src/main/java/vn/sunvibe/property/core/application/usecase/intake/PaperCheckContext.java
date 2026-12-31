package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What a checker reads before calling or meeting the landlord (property-create paper-owner spec 7.2). It speaks of one
 * evidence: the one the checker named, or the one that waits, else the latest acceptance, which can only be cancelled. The
 * lead's phone is never here. Whoever may not check the evidence, but may check the landlord's contact, gets with
 * {@code recheckOnly} what that needs; every other field is null for them, so that none reads as if there were nothing.
 *
 * @param version        the version of the intake this evidence stands on, which a command about it sends back
 * @param nameAfterCheck the name the checker compares with the paper
 */
@Builder
public record PaperCheckContext(
        String proofId, long version, long landlordVersion,
        @Schema(description = "The version of the questions to ask; an acceptance sends it back") String questionVersion,
        @Schema(description = "True for an acceptance, which can only be cancelled; false for evidence that waits") boolean accepted,
        @Schema(description = "False: the evidence stands on an earlier intake of the lead and can only be refused or cancelled")
        boolean onCurrentIntake,
        @Schema(description = "True: this caller may not check the evidence, only the landlord's contact, and every field that says"
                + " so is null. Before the contact changed, and for evidence that waits, they get no answer") boolean recheckOnly,
        @Schema(nullable = true, description = "Null when recheckOnly") Boolean gateReady,
        @Schema(description = "True: the landlord's contact waits for a check of its own, which comes first") boolean recheckDue,
        @Schema(nullable = true, description = "True: the landlord stopped everything after this evidence was recorded, so it can"
                + " only be refused or cancelled, and the landlord's paper is recorded again. Null when recheckOnly") Boolean stopped,
        @Schema(nullable = true, description = "A call or a meeting counts only when it came after this time, the last stop of the"
                + " lead's home, of the lead or of everything the landlord has; null when nothing ever stopped, and when"
                + " recheckOnly: the time in recheck counts then")
        Instant earliestContactAfter,
        @Schema(nullable = true, description = "The last stop on any home of the landlord, for a lead without a result: linked to"
                + " such a home, it needs a call or a meeting after that stop too. Null with a result or without such a stop, and"
                + " when recheckOnly")
        Instant latestStopOnAnyHome,
        @Schema(nullable = true, description = "When an account last withdrew its own confirmation on this lead. Null when"
                + " recheckOnly, whether or not one did")
        Instant accountWithdrawnAt,
        @Schema(nullable = true, description = "The withdrawals that staff recorded on this lead. Null when recheckOnly")
        LandlordWithdrawalsView.Entries withdrawals,
        @Schema(nullable = true, description = "True: the landlord has stopped everything at least once. Null when recheckOnly")
        Boolean landlordStoppedBefore,
        @Schema(nullable = true, description = "A hint: this caller has used their one counting refusal on this lead. Null when"
                + " recheckOnly") Boolean countingRefusalUsed,
        @Schema(description = "A hint: an acceptance would refuse the landlord's stored phone, and so would a recheck that keeps it")
        boolean storedPhoneNotAccepted,
        @Schema(description = "A hint: a recheck would refuse the phone that waits; false when none waits")
        boolean pendingPhoneNotAccepted,
        @Schema(nullable = true, description = "True: a manager said that the lead's landlord is the person of this record, so a"
                + " typed number that differs does not hold the acceptance; a call has to reach the stored phone. Null when"
                + " recheckOnly") Boolean boundByAnswer,
        @Schema(nullable = true, description = "True: a manager typed this evidence over an accepted one. Nobody typed a phone for"
                + " it, so phoneDiffers does not hold the acceptance; it waits for the recheck when the contact changed. Null when"
                + " recheckOnly") Boolean correction,
        @Schema(allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"}) String documentType,
        LocalDate documentDate, String fileReference,
        @Schema(nullable = true, description = "Null when recheckOnly") Instant recordedAt,
        @Schema(nullable = true, description = "Null once it is no longer kept, and when recheckOnly") String typedName,
        @Schema(nullable = true, description = "Null once it is no longer kept, and when recheckOnly") String typedPhone,
        @Schema(nullable = true, description = "True: the landlord's record was accepted before, so its name stands and is not taken"
                + " from the paper. Null when recheckOnly")
        Boolean recordInUse,
        @Schema(nullable = true) String storedName,
        @Schema(nullable = true, description = "Null after the landlord's record gave up its phone") String storedPhone,
        @Schema(nullable = true, description = "Null when recheckOnly") Boolean nameDiffers,
        @Schema(nullable = true, description = "Null when recheckOnly") Boolean phoneDiffers,
        @Schema(nullable = true) String pendingName,
        @Schema(nullable = true) String pendingPhone,
        @Schema(nullable = true, description = "The name to compare with the paper: the stored one of a record in use, else the"
                + " typed one. Null when recheckOnly") String nameAfterCheck,
        @Schema(description = "The landlord's stored phone is the lead's phone") boolean sameAsLeadPhone,
        @Schema(nullable = true, description = "The lead's phone may serve as the independent number when the landlord sent the lead."
                + " Null when recheckOnly: the one in recheck counts then")
        Boolean leadPhoneUsable,
        @Schema(nullable = true, description = "Only when the lead's phone never counts. NO_EARLIER_EVIDENCE is said in recheck alone",
                allowableValues = {"NO_ANSWER", "STAFF_PHONE", "STAFF_SENT_LEAD", "DROPPED", "NO_EARLIER_EVIDENCE"})
        String leadPhoneReason,
        @Schema(nullable = true, description = "The stopped homes that an acceptance has to speak of. Null when recheckOnly")
        Return returnAfterWithdrawal,
        @Schema(description = "The lead's other evidence that waits or was accepted and not cancelled; proofId of the query shows it")
        List<Evidence> otherEvidence,
        @Schema(nullable = true, description = "What a check of the landlord's contact needs; null while the contact waits for none")
        Recheck recheck,
        @Schema(description = "When the landlord's record gave up its phone, on whatever lead") PhoneNotes phoneReleases,
        @Schema(description = "When the own phone of a lead was let count again for this landlord") PhoneNotes phoneRestorations,
        @Schema(nullable = true, description = "Null when recheckOnly") Signals signals,
        @Schema(nullable = true, description = "The earlier refusals on this lead. Null when recheckOnly, whether or not there are"
                + " any") List<Refusal> refusals,
        @Schema(nullable = true, description = "What accounts that once confirmed this lead can still do, and what the landlord said"
                + " about them. Null when recheckOnly, and for a caller who may not check the lead's latest evidence on paper")
        AccountConfirmations accountConfirmations) {

    /** Lombok fills it; it prints nothing either. */
    public static class PaperCheckContextBuilder {

        @Override
        public String toString() {
            return "PaperCheckContextBuilder[]";
        }
    }

    /** What whoever checks the landlord's contact has to know, beside the stored and the pending values. */
    @Schema(name = "PaperCheckRecheck")
    public record Recheck(
            @Schema(description = "This caller had no part in the landlord's record, so they may send the check") boolean mayRecheck,
            @Schema(nullable = true, description = "A call or a meeting counts only when it came after this time: the last stop, or"
                    + " the last change of the contact")
            Instant earliestContactAfter,
            @Schema(nullable = true, description = "The phone that waits is the lead's phone; null when no phone waits")
            Boolean newPhoneSameAsLeadPhone,
            @Schema(description = "The lead's phone may serve as the independent number of this check when the landlord sent the lead")
            boolean leadPhoneUsable,
            @Schema(nullable = true, description = "Only when the lead's phone never counts for this check",
                    allowableValues = {"NO_ANSWER", "STAFF_PHONE", "STAFF_SENT_LEAD", "DROPPED", "NO_EARLIER_EVIDENCE"})
            String leadPhoneReason,
            @Schema(nullable = true, description = "The papers that a new name is compared with; null when no name waits")
            Papers evidences) {

        /** Nothing: a part of it comes from the landlord's papers. */
        @Override
        public String toString() {
            return "Recheck[]";
        }
    }

    /** The accepted evidence of the landlord, on whatever lead. */
    @Schema(name = "PaperCheckPapers")
    public record Papers(@Schema(description = "How many there are") long total,
                         @Schema(description = "The latest 250 of them, the last accepted first") List<Paper> newest) {

        @Override
        public String toString() {
            return "Papers[]";
        }
    }

    /** One accepted paper; it names no lead. */
    @Schema(name = "PaperCheckPaper")
    public record Paper(
            @Schema(allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"}) String documentType,
            LocalDate documentDate, String fileReference) {

        @Override
        public String toString() {
            return "Paper[]";
        }
    }

    /** What managers noted about a phone of this landlord. */
    @Schema(name = "PaperCheckPhoneNotes")
    public record PhoneNotes(@Schema(description = "How many there are") long total,
                             @Schema(description = "The latest 50 of them, the latest first") List<PhoneNote> newest) {

        @Override
        public String toString() {
            return "PhoneNotes[]";
        }
    }

    /** One note; it names no lead and nobody. */
    @Schema(name = "PaperCheckPhoneNote")
    public record PhoneNote(Instant recordedAt, String basis,
                            @Schema(description = "True: it was recorded on this lead") boolean ofThisLead) {

        @Override
        public String toString() {
            return "PhoneNote[]";
        }
    }

    /**
     * @param recordProofs                  the live evidence of this landlord, on any lead
     * @param recordRefusals                the refused evidence of this landlord, all time
     * @param recorderProofs                the evidence of this landlord that this evidence's recorder recorded
     * @param recorderRefusals              every refused evidence of that recorder
     * @param otherOpenLeadsOfPhone         the other open leads of the lead's phone that the caller can see
     * @param otherOwnersOnPhone            those whose live proof or result names another owner
     * @param evidencesOnLead               how often evidence was recorded on this lead
     * @param numbersOnLead                 how many different landlord's phones that evidence had, as far as is still known: a
     *                                      record whose own phone was erased counts as one more
     * @param staffPhonesRefusedOnLead      how often a phone that somebody gave on this lead was refused as a staff phone
     * @param discardedRecordsWithPhone     records nobody used that had this landlord's phone
     * @param otherIntakesWithFileReference other intakes with evidence of the same paper file
     */
    @Schema(name = "PaperCheckSignals")
    public record Signals(long recordProofs, long recordRefusals, long recorderProofs, long recorderRefusals,
                          long otherOpenLeadsOfPhone, long otherOwnersOnPhone, long evidencesOnLead,
                          @Schema(description = "How many different landlord's phones the evidence recorded on this lead had, as "
                                  + "far as is still known: evidence whose typed phone is gone counts by the phone of its landlord "
                                  + "record, and a record whose own phone was erased counts as one more, also when the same phone was "
                                  + "given again")
                          long numbersOnLead,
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
            boolean onCurrentIntake,
            @Schema(description = "True: it is of the same landlord as the evidence that is shown") boolean sameRecord) {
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

    /** What a checker asks the landlord about the accounts that once confirmed the lead; it names none and does not count them. */
    @Schema(name = "PaperCheckAccountConfirmations")
    public record AccountConfirmations(
            @Schema(description = "The version of the questions to ask; an answer sends it back") String questionVersion,
            @Schema(description = "True: an account that confirmed this lead can still stop it") boolean canStop,
            @Schema(description = "True: AGREED can be stored with the evidence shown, after a call or a meeting that is enough."
                    + " NOT_AGREED and IN_DOUBT can be whenever canStop is true or an answer holds") boolean endable,
            @Schema(description = "True: a manager had checked such an account, so AGREED needs a meeting") boolean managerChecked,
            @Schema(nullable = true, description = "The call or the meeting for AGREED has to come after this time; null when there is"
                    + " none")
            Instant callAfter,
            @Schema(nullable = true, description = "When an account last tried to stop the lead while an AGREED held, whatever was"
                    + " answered later; null when none ever did")
            Instant lastTriedInVain,
            @Schema(description = "How many answers there are") long total,
            @Schema(description = "The latest 50 of them, the latest first") List<AccountAnswer> answers) {

        @Override
        public String toString() {
            return "AccountConfirmations[]";
        }
    }

    /** One answer of the landlord about those accounts. */
    @Schema(name = "PaperCheckAccountAnswer")
    public record AccountAnswer(
            Instant recordedAt,
            @Schema(nullable = true, description = "The name of who recorded it") String recordedBy,
            OldConfirmationReply answer,
            @Schema(description = "Whose account it was, by the landlord's word") ConfirmationHolder confirmedBy,
            @Schema(nullable = true, description = "Null for IN_DOUBT") Instant contactedAt,
            @Schema(nullable = true, description = "Null for IN_DOUBT") CheckMethod method,
            @Schema(description = "The numbers called; empty without a call") List<CheckNumber> numbersUsed,
            @Schema(description = "Who sent the lead by the landlord's word",
                    allowableValues = {"LANDLORD", "OTHER_NOT_STAFF", "STAFF", "NOT_ASKED"}) String leadSentBy,
            String basis,
            @Schema(description = "True: an AGREED that still ends what those accounts can do. A NOT_AGREED or an IN_DOUBT never does")
            boolean holds) {

        @Override
        public String toString() {
            return "AccountAnswer[]";
        }
    }

    /** The id only: the rest is the landlord's or a checker's note. */
    @Override
    public String toString() {
        return "PaperCheckContext[" + proofId + "]";
    }
}
