package vn.sunvibe.listing.core.domain.policy.listing;

import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Who may decide a revision now (listing-publish BR-7, US-4 AC-4, E-6, E-11; listing BR-16; E06-S4 spec E06S4-D2 to D5):
 * a listing reviewer (LISTING_REVIEWER or ADMIN in the expanded authorities) who is none of the revision's authors and
 * not the agreement's current assigned Sale, whatever roles they hold, on a Pending review revision of a listing not
 * archived. Every reason that applies is answered, in {@link ReviewIneligibility} order; none means the caller may
 * decide. Pure: the caller reads the authors (E06S4-D3) and the assignee (E06S4-D4) first.
 */
public final class ListingReviewPolicy {

    private ListingReviewPolicy() {
    }

    /** The reasons the viewer may not decide the revision, in contract order; empty when they may. */
    public static List<ReviewIneligibility> ineligibility(Set<String> authorities, String viewerId,
                                                          String assigneeIdOrNull, Set<String> authors,
                                                          RevisionStatus status, boolean archived) {
        List<ReviewIneligibility> reasons = new ArrayList<>();
        if (!ListingAccessPolicy.holdsReviewerRole(authorities)) {
            reasons.add(ReviewIneligibility.NOT_A_REVIEWER);
        }
        if (viewerId != null && authors != null && authors.contains(viewerId)) {
            reasons.add(ReviewIneligibility.AUTHOR);
        }
        if (viewerId != null && viewerId.equals(assigneeIdOrNull)) {
            reasons.add(ReviewIneligibility.ASSIGNED_SALE);
        }
        if (status != RevisionStatus.PENDING_REVIEW) {
            reasons.add(ReviewIneligibility.NOT_PENDING);
        }
        if (archived) {
            reasons.add(ReviewIneligibility.LISTING_ARCHIVED);
        }
        return List.copyOf(reasons);
    }

    /**
     * The reasons the viewer may not reinstate an urgently unpublished listing (listing-publish BR-12, US-8 AC-4, E-14;
     * listing BR-16; E06-S8 spec E06S8-D12), in contract order; empty when they may: not a listing reviewer, an author of
     * the Live revision ({@code liveAuthors}, empty when none is live), the agreement's current assigned Sale whatever
     * roles they hold. The urgent unpublisher and the authors of the waiting Approved revision are not excluded.
     */
    public static List<ReviewIneligibility> reinstatementIneligibility(Set<String> authorities, String viewerId,
                                                                       String assigneeIdOrNull,
                                                                       Set<String> liveAuthors) {
        List<ReviewIneligibility> reasons = new ArrayList<>();
        if (!ListingAccessPolicy.holdsReviewerRole(authorities)) {
            reasons.add(ReviewIneligibility.NOT_A_REVIEWER);
        }
        if (viewerId != null && liveAuthors != null && liveAuthors.contains(viewerId)) {
            reasons.add(ReviewIneligibility.AUTHOR);
        }
        if (viewerId != null && viewerId.equals(assigneeIdOrNull)) {
            reasons.add(ReviewIneligibility.ASSIGNED_SALE);
        }
        return List.copyOf(reasons);
    }
}
