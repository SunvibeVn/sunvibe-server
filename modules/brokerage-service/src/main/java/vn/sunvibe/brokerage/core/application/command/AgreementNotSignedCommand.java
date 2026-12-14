package vn.sunvibe.brokerage.core.application.command;

/**
 * The basis lead's assigned Sale records that the owner did not sign the version locked for signing, with an optional
 * reason (brokerage-agreement US-2 AC-3, BR-10; E05-S11 spec S11-D5).
 *
 * @param reasonOrNull the reason as written; private (brokerage-agreement BR-17)
 */
public record AgreementNotSignedCommand(String agreementId, long expectedDataVersion, int versionNo,
                                        String reasonOrNull) {

    /** brokerage-agreement BR-17: the reason stays out of every log line. */
    @Override
    public String toString() {
        return "AgreementNotSignedCommand[" + agreementId + ", " + versionNo + ", dataVersion=" + expectedDataVersion
                + "]";
    }
}
