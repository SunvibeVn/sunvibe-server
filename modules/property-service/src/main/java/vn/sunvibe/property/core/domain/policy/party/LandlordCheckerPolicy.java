package vn.sunvibe.property.core.domain.policy.party;

import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;

import java.util.List;
import java.util.Set;

/**
 * Who may not check evidence on paper, or the contact of a landlord record (property-create paper-owner spec 5.2;
 * property-create BR-26, BR-29): whoever had a part in the lead, in the evidence, or in the contact that the check would call.
 * The role is asked elsewhere.
 */
public final class LandlordCheckerPolicy {

    private LandlordCheckerPolicy() {
    }

    /**
     * What one evidence and its landlord record tell of those who worked on them.
     *
     * @param work                          what the lead's work leaves behind, as for an account's confirmation
     * @param visitorsOrNull                who made or recorded each survey an intake of the lead stood on; null when one of
     *                                      them has no answer, and then nobody checks
     * @param recordersSinceLastAcceptance  who recorded this evidence, and any other of its intake since the last acceptance that
     *                                      counts: sending a colleague's values again frees nobody
     * @param createdByUserId               who made the record; excluded always
     * @param verified                      somebody checked the contact in use
     * @param nameByUserId                  who typed its name; excluded until it is verified
     * @param phoneByUserId                 who typed its phone, the same
     */
    public record EvidenceFacts(OwnerCheckerPolicy.Work work, Set<String> visitorsOrNull,
                                Set<String> recordersSinceLastAcceptance, String createdByUserId, boolean verified,
                                String nameByUserId, String phoneByUserId) {
    }

    public static boolean excluded(String userId, EvidenceFacts facts) {
        return OwnerCheckerPolicy.hasWorked(userId, facts.work())
                || facts.visitorsOrNull() == null || facts.visitorsOrNull().contains(userId)
                || facts.recordersSinceLastAcceptance().contains(userId)
                || madeOrTyped(userId, facts.createdByUserId(), facts.verified(), facts.nameByUserId(), facts.phoneByUserId());
    }

    /**
     * What a landlord record tells of those who worked on it, on whatever lead.
     *
     * @param works                      of each lead whose evidence was ever accepted for the record, a cancelled acceptance
     *                                   included, and of the lead the command comes from
     * @param visitorsOrNull             who made or recorded each survey an intake of these leads stood on; null when one of them
     *                                   has no answer, and then nobody checks
     * @param recordersOfWaitingEvidence who recorded evidence of the record that nobody has checked yet
     * @param createdBy                  who made the record
     * @param typers                     who typed a name or phone of it, in use or pending
     * @param actorsSinceTheMark         who changed or released its contact, or corrected evidence of it, since it has to be
     *                                   checked again
     */
    public record RecordFacts(List<OwnerCheckerPolicy.Work> works, Set<String> visitorsOrNull,
                              Set<String> recordersOfWaitingEvidence, String createdBy, Set<String> typers,
                              Set<String> actorsSinceTheMark) {
    }

    /** The contact is checked for every home of the landlord at once, so a part in any of its leads excludes. */
    public static boolean excluded(String userId, RecordFacts facts) {
        return facts.works().stream().anyMatch(work -> OwnerCheckerPolicy.hasWorked(userId, work))
                || facts.visitorsOrNull() == null || facts.visitorsOrNull().contains(userId)
                || facts.recordersOfWaitingEvidence().contains(userId) || userId.equals(facts.createdBy())
                || facts.typers().contains(userId) || facts.actorsSinceTheMark().contains(userId);
    }

    /** Whoever made a landlord record, or typed a name or phone of it that nobody has checked yet. */
    public static boolean madeOrTyped(String userId, String createdByUserId, boolean verified, String nameByUserId,
                                      String phoneByUserId) {
        return userId.equals(createdByUserId) || !verified && (userId.equals(nameByUserId) || userId.equals(phoneByUserId));
    }
}
