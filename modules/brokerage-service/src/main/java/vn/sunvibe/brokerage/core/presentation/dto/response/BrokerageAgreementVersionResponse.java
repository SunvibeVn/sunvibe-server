package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One version of a brokerage agreement with its content (E05-S2 spec 4; E05-S3 spec 4, S3-D14; E05-S4 spec S4-D10),
 * the owner's answer (E05-S5 spec S5-D13), its activation (E05-S6 spec S6-D21) and the record of its signed paper
 * (E05-S11 spec S11-D12); the staff detail and the owner's read share it, and the owner's read answers the activation and
 * the paper record null.
 */
@Schema(name = "BrokerageAgreementVersion")
public record BrokerageAgreementVersionResponse(
        int versionNo,
        @Schema(allowableValues = {"DRAFT", "AWAITING_OWNER", "OWNER_CONFIRMED", "ACTIVATED", "EFFECTIVE", "SUPERSEDED",
                "OWNER_REJECTED", "LAPSED", "ACTIVATION_REFUSED", "CANCELLED"})
        String status,
        @Schema(description = "A calendar date in Vietnam time")
        LocalDate startDate,
        @Schema(description = "A calendar date in Vietnam time")
        LocalDate endDate,
        Instant createdAt,
        @Schema(allowableValues = {"SUNVIBE_CHANNELS"}, description = "The advertising permission: sunvibe.vn and staff"
                + " sending the listing link, for the version's period (brokerage-agreement BR-9)")
        String advertisingScope,
        @Schema(nullable = true, description = "Public photos of the interior and common areas; null = not answered yet")
        Boolean photoConsent,
        @Schema(description = "Public photos of the exterior; true only with photoConsent true")
        boolean exteriorPhotoConsent,
        BrokerageAgreementTermsResponse terms,
        BrokerageAgreementFeePolicyResponse feePolicy,
        @Schema(nullable = true, description = "When the version was locked for signing; null for a version never"
                + " locked")
        Instant sentAt,
        @Schema(nullable = true, description = "7 days after the lock: the paper record's deadline, exclusive; null for a"
                + " version never locked")
        Instant answerBy,
        @Schema(nullable = true, description = "Old path only: the landlord's online answer, when they confirmed or"
                + " declined the version; null on the paper path")
        Instant ownerAnsweredAt,
        @Schema(nullable = true, description = "Old path only: the landlord's online answer, their private reason for"
                + " declining; null on the paper path or when none was given")
        String ownerRejectionReason,
        @Schema(nullable = true, description = "14 days after the paper record (old path: after the landlord's online"
                + " confirmation), exclusive, whatever the status now: until when a manager may activate the version;"
                + " null when neither happened")
        Instant activateBy,
        @Schema(nullable = true, description = "A manager's activation decision; staff only, always null in the owner's"
                + " read")
        BrokerageAgreementVersionActivationResponse activation,
        @Schema(nullable = true, description = "What staff recorded for the signed paper, or that the owner did not sign;"
                + " staff only, always null in the owner's read; null when nothing was recorded")
        BrokerageAgreementPaperRecordResponse paperRecord) {

    /** brokerage-agreement BR-17: the owner's reason and the paper record stay out of every log line. */
    @Override
    public String toString() {
        return "BrokerageAgreementVersionResponse[" + versionNo + ", " + status + "]";
    }
}
