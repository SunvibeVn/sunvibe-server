package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One duplicate case for a manager (property-create intake spec 7.2). It holds an address and the manager's basis, so it stays out
 * of every log. Whether the owners match is read each time; no user id shows. Who the owners are shows while the case asks whether
 * they are one person, or an answer about that can be corrected, and only to somebody independent of both sides (property-create
 * paper-owner spec 7.3).
 *
 * @param outcome null until a decision
 * @param basis   null until a decision; once an answer about the owners is stored, null for whoever may not read them,
 *                because people write names there
 */
public record InventoryCaseView(String caseId,
                                @Schema(allowableValues = {"OPEN", "DECIDED", "CLOSED"}) String status,
                                @Schema(allowableValues = {"ADDRESS", "PIN", "INTAKE", "LINK_PLACE"}) String signal,
                                @Schema(nullable = true, allowableValues = {"DIFFERENT_ASSET", "SAME_ASSET"}) String outcome,
                                @Schema(nullable = true, description = "Null until a decision. Once an answer about the owners is"
                                        + " stored, null whenever the owners are not shown: people write names there")
                                String basis,
                                @Schema(nullable = true) Instant decidedAt,
                                IntakeSide intake, Candidate candidate,
                                @Schema(nullable = true, description = "The intake that waits for the other side; only when both"
                                        + " sides were ruled to be one home") String waitingIntakeId,
                                @Schema(description = "The case's intake, then the other side") List<OwnerSide> ownerSides,
                                @Schema(description = "One entry per owner of the waiting intake that counts for the case; empty"
                                        + " unless both sides were ruled to be one home") List<OwnerAnswer> ownerAnswers,
                                @Schema(description = "A manager has to say whether two owners are one person")
                                boolean ownerAnswerDue, long version) {

    @Schema(name = "InventoryCaseIntake")
    public record IntakeSide(String intakeId, String leadCode, String wardName, List<OwnerRequestSnapshot.Part> parts) {
    }

    /**
     * @param kind         PROPERTY or INTAKE
     * @param intakeId     null for a property
     * @param code         the property's code, or the lead's
     * @param ownerMatches null when one of the two owners is not known
     * @param surveyedPlaces the links of a home, wherever they were surveyed, because a code that one brought can make the hit at the
     *                       place of another (property-create intake spec 4.10, SP-7)
     */
    @Schema(name = "InventoryCaseCandidate")
    public record Candidate(@Schema(allowableValues = {"PROPERTY", "INTAKE"}) String kind,
                            @Schema(nullable = true) String intakeId, String code, Boundary boundary,
                            List<OwnerRequestSnapshot.Part> units,
                            @Schema(nullable = true, description = "Null when one of the two owners is not known")
                            Boolean ownerMatches,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                                    description = "The places at which completed links to this home were surveyed, by intake id;"
                                            + " empty when there is none or the candidate is an intake.")
                            List<SurveyedPlace> surveyedPlaces,
                            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                                    description = "The other decisions made before this one on this intake and this home, or on"
                                            + " this intake and one that completed on this home, the oldest first.")
                            List<EarlierRuling> earlierRulings) {
    }

    /**
     * Where the lead of one link was surveyed. A mark of another kind than WRONG_ASSET is not told: it only leaves the survey not
     * current.
     *
     * @param addressText the normalized text, which is the one that was compared
     * @param codes       the codes that this lead surveyed; those of the home's units may be others
     */
    @Schema(name = "InventoryCaseSurveyedPlace")
    public record SurveyedPlace(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String leadCode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String addressText,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> codes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether this place matches the place of the intake that asks.") boolean atIntakePlace,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether this survey is marked as being of another asset.") boolean markedWrongAsset,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether the lead still stands on this survey. When false, the survey cannot be marked any more."
                            + " True does not say that it can be: a closed lead takes no mark.") boolean surveyCurrent,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether a manager ruled a later intake of this lead to be a different asset from the home.")
            boolean ruledOut) {

        @Override
        public String toString() {
            return "SurveyedPlace[" + leadCode + "]";
        }
    }

    /** Why it was ruled so is read in that case, under its own rules. */
    @Schema(name = "InventoryCaseEarlierRuling")
    public record EarlierRuling(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String caseId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ADDRESS", "PIN", "INTAKE", "LINK_PLACE"})
            String signal,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"DIFFERENT_ASSET", "SAME_ASSET"}) String outcome,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant decidedAt) {
    }

    @Schema(name = "InventoryCaseBoundary")
    public record Boundary(@Schema(nullable = true) String assetType, @Schema(nullable = true) String layout, String wardName,
                           @Schema(nullable = true) String addressText) {

        @Override
        public String toString() {
            return "Boundary[" + assetType + "]";
        }
    }

    /**
     * @param proofId      the evidence that the owner is read from, and that an answer names as the other side's
     * @param answerNeeded a ruling that both sides are one home, under which this one waits, needs an answer; every reader sees it
     */
    @Schema(name = "InventoryCaseOwnerSide")
    public record OwnerSide(@Schema(nullable = true, description = "Null for a home") String intakeId,
                            @Schema(nullable = true, description = "Null for a home, and while the owner of an open intake is not"
                                    + " known") String proofId,
                            boolean answerNeeded,
                            @Schema(nullable = true, description = "Null while nobody knows them, while no answer about the"
                                    + " owners is possible, and for a caller who is not independent of both sides") Owner owner) {

        @Override
        public String toString() {
            return "OwnerSide[" + proofId + "]";
        }
    }

    /**
     * One owner of the waiting intake and what was said last about them and the other side's owner.
     *
     * @param proofId    their latest accepted evidence, which an answer names
     * @param mayAnswer  this caller may give, correct or repeat the answer now
     * @param otherOwner whom the answer was about, also when the other side has another owner by now
     */
    @Schema(name = "InventoryCaseOwnerAnswer")
    public record OwnerAnswer(String proofId,
                              @Schema(nullable = true, allowableValues = {"SAME_PERSON", "OTHER_PERSON"}) String answer,
                              @Schema(nullable = true) Instant answeredAt, boolean due, boolean mayAnswer,
                              @Schema(nullable = true, description = "Null while no answer about the owners is possible, and"
                                      + " for a caller who is not independent of both sides") Owner owner,
                              @Schema(nullable = true, description = "Null without an answer, and where the owner is null")
                              Owner otherOwner) {

        @Override
        public String toString() {
            return "OwnerAnswer[" + proofId + "]";
        }
    }

    /** Of an account only the kind; the name is that of the landlord's record. */
    @Schema(name = "InventoryCaseOwner")
    public record Owner(@Schema(allowableValues = {"ACCOUNT", "PAPER"}) String kind, @Schema(nullable = true) String fullName,
                        @Schema(nullable = true, allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"})
                        String documentType, @Schema(nullable = true) LocalDate documentDate) {

        @Override
        public String toString() {
            return "Owner[" + kind + "]";
        }
    }

    @Override
    public String toString() {
        return "InventoryCaseView[" + caseId + "]";
    }
}
