package vn.sunvibe.brokerage.core.application.command;

/**
 * One version a batch paper record covers: its agreement, its number and the data version the caller read
 * (brokerage-agreement US-2 AC-4; E05-S11 spec S11-D4).
 */
public record AgreementPaperItemInput(String agreementId, int versionNo, long expectedDataVersion) {
}
