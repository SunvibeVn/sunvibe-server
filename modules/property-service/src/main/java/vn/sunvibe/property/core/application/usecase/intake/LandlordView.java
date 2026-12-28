package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The landlord as staff read them (property-create paper-owner spec 5.3). An assignee gets what was typed on this lead, and the
 * stored name and phone only while the current intake's evidence is accepted; nothing tells them that the number was known
 * before. A manager without a part in the lead gets the stored record behind an acceptance, in {@code managed} and beside it.
 */
@Schema(name = "IntakeLandlord")
public record LandlordView(
        @Schema(description = "As in the lead's block: where the latest evidence of the current intake stands, also when managed"
                + " names another one", allowableValues = {"NONE", "REFUSED", "CHECK_REQUIRED", "WITHDRAWN", "STOPPED", "RECHECK_REQUIRED",
                "PROPERTY_PAUSED", "CHECKED", "CASE_ANSWERED"}) String state,
        @Schema(nullable = true, description = "Only when refused; of the same evidence as the state, also when managed names"
                + " another one", allowableValues = {"DOCUMENT_MISMATCH", "LANDLORD_DENIED", "OTHER_PERSON", "OTHER",
                "DOCUMENT_MISSING", "OUT_OF_SCOPE", "PHONE_OUTDATED"}) String refusalReason,
        @Schema(nullable = true, description = "Null before the first evidence, and when it is no longer kept") String fullName,
        @Schema(nullable = true, description = "Null before the first evidence, and when it is no longer kept") String phone,
        @Schema(nullable = true, allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"}) String documentType,
        @Schema(nullable = true) LocalDate documentDate,
        @Schema(nullable = true) String fileReference,
        @Schema(nullable = true, description = "The record of accepted evidence of this lead, for managers who do not work the"
                + " lead; null for its assignee, for whoever recorded its latest evidence, and without an acceptance that counts")
        Managed managed) {

    /** What belongs to the record of {@code proofId}; then the name, phone and document fields of the view are its own too. */
    @Schema(name = "LandlordManaged")
    public record Managed(String proofId, long landlordVersion,
                          @Schema(allowableValues = {"ACTIVE", "STOPPED"}) String recordState,
                          @Schema(nullable = true, description = "The contact has to be checked again since then")
                          Instant recheckSince,
                          @Schema(nullable = true) String pendingName,
                          @Schema(nullable = true) String pendingPhone,
                          @Schema(description = "How many homes of the landlord there are; a command about all of them sends"
                                  + " it back") int affectedProperties,
                          @Schema(description = "When the landlord stopped everything, on whatever lead it was recorded")
                          LandlordWithdrawalsView.Entries stops,
                          @Schema(description = "The withdrawals that staff recorded on this lead")
                          LandlordWithdrawalsView.Entries withdrawals,
                          @Schema(nullable = true, description = "After a change of the name or phone; null for a SALE_LEADER, who"
                                  + " changes neither") CheckLeft change,
                          @Schema(nullable = true, description = "After a release of the phone; null for a SALE_LEADER, and when"
                                  + " the landlord has no phone") CheckLeft release,
                          @Schema(description = "The other landlords that this lead spoke for, the last accepted first; empty for"
                                  + " a lead with one") List<OtherRecord> otherLandlords) {

        /** The evidence and the state only: the rest is the landlord's. */
        @Override
        public String toString() {
            return "Managed[" + proofId + ", " + recordState + "]";
        }
    }

    /** Another landlord of the lead, by its latest acceptance that was not cancelled; proofId of the query shows them. */
    @Schema(name = "LandlordOtherRecord")
    public record OtherRecord(String proofId) {
    }

    /** Who and what would be left to check the landlord's contact again (property-create paper-owner spec 4.6). */
    @Schema(name = "LandlordCheckLeft", description = "When one of the two is 0, the command wants deadEndConfirmed")
    public record CheckLeft(
            @Schema(description = "Managers who would have no part in the landlord's record") int checkersLeft,
            @Schema(description = "Leads whose own phone could be called as an independent number") int leadNumbersLeft) {
    }

    /** The state only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordView[" + state + "]";
    }
}
