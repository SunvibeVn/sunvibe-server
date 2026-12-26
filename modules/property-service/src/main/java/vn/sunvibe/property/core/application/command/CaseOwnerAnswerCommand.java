package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;

/**
 * What a manager says about the two owners of a decided case, as sent; the use case cleans the basis (property-create
 * paper-owner spec 7.1).
 *
 * @param proofId            the accepted proof of the waiting intake whose owner the answer is about
 * @param otherProofIdOrNull the proof of the other side that the caller read; null for a home that the case names, and while
 *                           nobody knows the owner there
 * @param expectedVersion    the version of the case
 */
public record CaseOwnerAnswerCommand(String proofId, String otherProofIdOrNull, OwnerAnswer answer, String basis,
                                     long expectedVersion) {

    /** The evidence and the version only: the rest is about the landlords. */
    @Override
    public String toString() {
        return "CaseOwnerAnswerCommand[" + proofId + ", " + expectedVersion + "]";
    }
}
