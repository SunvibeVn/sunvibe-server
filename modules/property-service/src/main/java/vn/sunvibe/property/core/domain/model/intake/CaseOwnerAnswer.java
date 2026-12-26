package vn.sunvibe.property.core.domain.model.intake;

import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;

import java.time.Instant;

/**
 * What a manager said about the two owners of one home in a decided case; answers are only ever added (property-create
 * paper-owner spec 4.10). It holds both owners as they were read then, so it goes on speaking of them when one side has
 * another landlord later.
 *
 * @param id                  a Snowflake the caller draws, so answers of one moment keep their order
 * @param waitingProofId      the proof of the waiting intake it speaks of
 * @param targetPartyIdOrNull the record that the landlord of the waiting intake is: the other owner, exactly for "same
 *                            person" about two records
 * @param basis               the manager's note, never logged: {@link #toString} leaves it out
 */
public record CaseOwnerAnswer(long id, String caseId, String waitingProofId, OwnerRef waitingOwner, OwnerRef otherOwner,
                              OwnerAnswer answer, String targetPartyIdOrNull, String basis, String answeredByUserId,
                              Instant answeredAt) {

    public CaseOwnerAnswer {
        if (caseId == null || waitingProofId == null || answer == null || basis == null || answeredByUserId == null
                || answeredAt == null) {
            throw new IllegalArgumentException("An answer needs its case, its proof, its basis, its author and its time.");
        }
        if (waitingOwner == null || otherOwner == null || waitingOwner.equals(otherOwner)) {
            throw new IllegalArgumentException("An answer speaks of two different owners.");
        }
    }

    public static CaseOwnerAnswer of(long id, String caseId, String waitingProofId, OwnerRef waitingOwner,
                                     OwnerRef otherOwner, OwnerAnswer answer, String basis, String answeredByUserId,
                                     Instant answeredAt) {
        return new CaseOwnerAnswer(id, caseId, waitingProofId, waitingOwner, otherOwner, answer,
                samePersonOfTwoRecords(waitingOwner, otherOwner, answer) ? otherOwner.id() : null, basis, answeredByUserId,
                answeredAt);
    }

    /** "Same person" about two landlord records: only this can lead the waiting intake to the other record. */
    public boolean samePersonOfTwoRecords() {
        return samePersonOfTwoRecords(waitingOwner, otherOwner, answer);
    }

    private static boolean samePersonOfTwoRecords(OwnerRef waitingOwner, OwnerRef otherOwner, OwnerAnswer answer) {
        return answer == OwnerAnswer.SAME_PERSON && waitingOwner != null && waitingOwner.isParty() && otherOwner != null
                && otherOwner.isParty();
    }

    @Override
    public String toString() {
        return "CaseOwnerAnswer[" + id + " " + caseId + "]";
    }
}
