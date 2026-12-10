package vn.sunvibe.brokerage.core.application.command;

import java.time.Instant;
import java.time.LocalDate;

/**
 * An independent manager activates the version awaiting activation, against the activation statement of its basis
 * (brokerage-agreement US-3 AC-1, AC-2, BR-11; E05-S6 spec S6-D1, S6-D3; E05-S11 spec S11-D6): on the paper basis with
 * the time they called the owner; on the old path (the owner's online confirmation, where online answers stay open)
 * with the signed document's values. The values are as sent: the service checks them with its own clock reading, so
 * its 400 comes before any read (plan E05S6-P4).
 *
 * @param statementVersion      the version of the activation statement the manager made
 * @param documentNumber        the signed document's number, old path only; private (brokerage-agreement BR-17)
 * @param signedOn              its signing date, a calendar date in Vietnam, old path only
 * @param sunvibeSignatoryName  Sunvibe's signatory's name as written on it, old path only; private
 * @param sunvibeSignatoryTitle Sunvibe's signatory's title as written on it, old path only; private
 * @param ownerCalledAtOrNull   when the manager called the owner, on the paper basis; private
 */
public record AgreementActivateCommand(String agreementId, long expectedDataVersion, int versionNo,
                                       String statementVersion, String documentNumber, LocalDate signedOn,
                                       String sunvibeSignatoryName, String sunvibeSignatoryTitle,
                                       Instant ownerCalledAtOrNull) {

    /** brokerage-agreement BR-17: the document's values and the call time stay out of every log line. */
    @Override
    public String toString() {
        return "AgreementActivateCommand[" + agreementId + ", " + versionNo + ", dataVersion=" + expectedDataVersion
                + "]";
    }
}
