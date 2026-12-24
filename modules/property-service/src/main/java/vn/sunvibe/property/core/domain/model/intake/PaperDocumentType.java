package vn.sunvibe.property.core.domain.model.intake;

/** The original document staff saw (property-create paper-owner spec 4.3). */
public enum PaperDocumentType {
    TITLE_CERTIFICATE,
    SALE_CONTRACT,
    /** An authorization is recorded and refused: it is never accepted as evidence of an owner. */
    AUTHORIZATION
}
