package vn.sunvibe.brokerage.core.domain.model.agreement;

import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.LocalDate;

/**
 * The signed paper document staff record for a version, as written on it (brokerage-agreement US-2 AC-1, BR-10; E05-S11
 * spec S11-D3): its type, number and signing date, the owner's signatory and the name and title of Sunvibe's signatory.
 * Sunvibe keeps no copy of the document itself. Private (brokerage-agreement BR-17): no value appears in a text of this
 * record.
 */
public record PaperDocument(PaperDocumentType type, String number, LocalDate signedOn, String ownerSignatoryName,
                            String sunvibeSignatoryName, String sunvibeSignatoryTitle) {

    /** Technical bound of the document number, in UTF-16 units: the bound of {@link SignedDocument}. */
    public static final int MAX_NUMBER_LENGTH = SignedDocument.MAX_NUMBER_LENGTH;
    /** Technical bound of each signatory's name and of the title, in UTF-16 units: the bound of {@link SignedDocument}. */
    public static final int MAX_SIGNATORY_LENGTH = SignedDocument.MAX_SIGNATORY_LENGTH;

    /**
     * The combinations the store allows (E05-S11 spec S11-D3): every part set, each text trimmed and non-blank within its
     * bound.
     *
     * @throws IllegalArgumentException another combination: a data fault when loaded
     */
    public PaperDocument {
        if (type == null || signedOn == null) {
            throw new IllegalArgumentException("A paper document needs its type and signing date.");
        }
        requireText(number, MAX_NUMBER_LENGTH);
        requireText(ownerSignatoryName, MAX_SIGNATORY_LENGTH);
        requireText(sunvibeSignatoryName, MAX_SIGNATORY_LENGTH);
        requireText(sunvibeSignatoryTitle, MAX_SIGNATORY_LENGTH);
    }

    /**
     * The document as entered, each text trimmed (E05-S11 spec S11-D3): the number 1 to 50 units, each name and the title
     * 1 to 100 units, none holding a character that can hide the text (the rule of E05-S4 spec S4-D3); the signing date
     * from 2000-01-01 to {@code todayInVietnam}, since a document is not signed in the future. The first failing field
     * refuses it; a missing part is the request's own validation's answer, so it reaches the compact constructor.
     *
     * @throws AgreementContentException on {@code document.number}, {@code document.signedOn},
     *                                   {@code document.ownerSignatoryName}, {@code document.sunvibeSignatoryName} or
     *                                   {@code document.sunvibeSignatoryTitle}
     * @throws IllegalArgumentException  a missing part
     */
    public static PaperDocument of(PaperDocumentType type, String number, LocalDate signedOn, String ownerSignatoryName,
                                   String sunvibeSignatoryName, String sunvibeSignatoryTitle, LocalDate todayInVietnam) {
        String trimmedNumber = text(number, MAX_NUMBER_LENGTH, "document.number");
        if (signedOn != null && (signedOn.isBefore(AgreementPeriod.EARLIEST) || signedOn.isAfter(todayInVietnam))) {
            throw new AgreementContentException("document.signedOn");
        }
        String owner = text(ownerSignatoryName, MAX_SIGNATORY_LENGTH, "document.ownerSignatoryName");
        String name = text(sunvibeSignatoryName, MAX_SIGNATORY_LENGTH, "document.sunvibeSignatoryName");
        String title = text(sunvibeSignatoryTitle, MAX_SIGNATORY_LENGTH, "document.sunvibeSignatoryTitle");
        return new PaperDocument(type, trimmedNumber, signedOn, owner, name, title);
    }

    /** The trimmed text, or null for a missing one (refused by the compact constructor). */
    private static String text(String valueOrNull, int maxLength, String field) {
        if (valueOrNull == null) {
            return null;
        }
        String value = valueOrNull.strip();
        if (value.isEmpty() || value.length() > maxLength || AgreementText.hidesText(value)) {
            throw new AgreementContentException(field);
        }
        return value;
    }

    private static void requireText(String value, int maxLength) {
        if (value == null || value.isBlank() || !value.equals(value.strip()) || value.length() > maxLength) {
            throw new IllegalArgumentException("A paper document's texts are trimmed and within their bounds.");
        }
    }

    /** brokerage-agreement BR-17: the document's values stay out of every log line. */
    @Override
    public String toString() {
        return "PaperDocument[hidden]";
    }
}
