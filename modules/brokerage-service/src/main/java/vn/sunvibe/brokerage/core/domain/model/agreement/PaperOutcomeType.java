package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * What staff recorded for a version locked for signing (brokerage-agreement US-2 AC-1, AC-3, BR-10; E05-S11 spec S11-D3):
 * the owner signed the paper document, or did not sign it. Stored on the version.
 */
public enum PaperOutcomeType {
    SIGNED,
    NOT_SIGNED
}
