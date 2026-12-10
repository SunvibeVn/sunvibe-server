package vn.sunvibe.brokerage.core.domain.model.agreement;

import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;

/**
 * What staff recorded for a version locked for signing (brokerage-agreement US-2 AC-1, AC-3, BR-10; E05-S11 spec S11-D3):
 * who recorded it and when, and either the signed document with the recording statement's version, or that the owner did
 * not sign, with an optional reason. brokerage-agreement BR-5: a record never changes once made; the version holds at
 * most one.
 *
 * @param statementVersionOrNull the recording statement read ({@link RecordingStatement#VERSION}); set exactly for
 *                               {@link PaperOutcomeType#SIGNED}
 * @param documentOrNull         the signed document; set exactly for {@link PaperOutcomeType#SIGNED}
 * @param notSignedReasonOrNull  staff's optional reason, only for {@link PaperOutcomeType#NOT_SIGNED}; private
 *                               (brokerage-agreement BR-17)
 */
public record PaperRecord(PaperOutcomeType outcome, String recordedByUserId, Instant recordedAt,
                          String statementVersionOrNull, PaperDocument documentOrNull, String notSignedReasonOrNull) {

    /** Technical bound of the reason, in UTF-16 units: the bound of the owner's rejection reason. */
    public static final int MAX_REASON_LENGTH = OwnerAnswer.MAX_REASON_LENGTH;

    /**
     * The combinations the store allows (E05-S11 spec S11-D3): outcome, recorder and time set; SIGNED holds a statement
     * version and a document and no reason; NOT_SIGNED holds no statement version and no document.
     *
     * @throws IllegalArgumentException another combination: a data fault when loaded
     */
    public PaperRecord {
        if (outcome == null || recordedByUserId == null || recordedAt == null) {
            throw new IllegalArgumentException("A paper record needs its outcome, recorder and time.");
        }
        if (outcome == PaperOutcomeType.SIGNED
                && (statementVersionOrNull == null || documentOrNull == null || notSignedReasonOrNull != null)) {
            throw new IllegalArgumentException("A signed record holds the statement version and the document, no reason.");
        }
        if (outcome == PaperOutcomeType.NOT_SIGNED && (statementVersionOrNull != null || documentOrNull != null)) {
            throw new IllegalArgumentException("A not-signed record holds no statement version and no document.");
        }
    }

    /** brokerage-agreement US-2 AC-1: the owner signed this document; staff read the recording statement. */
    public static PaperRecord signed(String userId, Instant at, String statementVersion, PaperDocument document) {
        return new PaperRecord(PaperOutcomeType.SIGNED, userId, at, statementVersion, document, null);
    }

    /**
     * brokerage-agreement US-2 AC-3: the owner did not sign, with an optional reason. The reason is trimmed; absent or blank
     * stores none; else it holds 1 to 500 UTF-16 units and no character that can hide the text (the rule of
     * {@link OwnerAnswer#rejected}).
     *
     * @throws AgreementContentException on {@code reason}: too long, or a hidden character
     */
    public static PaperRecord notSigned(String userId, Instant at, String reasonOrNull) {
        return new PaperRecord(PaperOutcomeType.NOT_SIGNED, userId, at, null, null, reason(reasonOrNull));
    }

    private static String reason(String reasonOrNull) {
        if (reasonOrNull == null) {
            return null;
        }
        String reason = reasonOrNull.strip();
        if (reason.isEmpty()) {
            return null;
        }
        if (reason.length() > MAX_REASON_LENGTH || AgreementText.hidesText(reason)) {
            throw new AgreementContentException("reason");
        }
        return reason;
    }

    /** brokerage-agreement BR-17: the outcome only, never the recorder, the document or the reason. */
    @Override
    public String toString() {
        return "PaperRecord[" + outcome + "]";
    }
}
