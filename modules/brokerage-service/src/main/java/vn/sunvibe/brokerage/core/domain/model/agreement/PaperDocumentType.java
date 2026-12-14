package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * The kind of signed paper document recorded for a version (brokerage-agreement US-2 AC-1, BR-10; E05-S11 spec S11-D3):
 * the agreement itself, or an annex for a later version. Stored on the version and exposed.
 */
public enum PaperDocumentType {
    CONTRACT,
    ANNEX
}
