package vn.sunvibe.property.core.domain.model.intake;

/** Why a checker refused evidence on paper (property-create paper-owner spec 4.4). */
public enum PaperRefusalReason {
    DOCUMENT_MISMATCH,
    LANDLORD_DENIED,
    OTHER_PERSON,
    OTHER,
    DOCUMENT_MISSING,
    OUT_OF_SCOPE,
    PHONE_OUTDATED
}
