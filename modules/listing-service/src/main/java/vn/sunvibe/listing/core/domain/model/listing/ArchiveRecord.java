package vn.sunvibe.listing.core.domain.model.listing;

import java.time.Instant;
import java.util.Set;

/**
 * The one archive of a listing (listing-publish US-9 AC-1, AC-2; E06-S9 spec E06S9-D3, D4; plan E06S9-P2): its reason
 * group, the note or none, who archived it (none for the system), when the archive was stored and the state it left. The
 * rules of the table's CHECKs hold here too: a person's group with its actor, the system's group without an actor and
 * without a note, and one of the four unarchived states as the state left. The note is private staff text (listing BR-2,
 * listing-publish BR-17): the text of this record names the listing only.
 */
public record ArchiveRecord(String listingId, ArchiveReasonGroup reasonGroup, StopNote noteOrNull,
                            String archivedByOrNull, Instant archivedAt, ListingState stateBefore) {

    /** E06S9-D5: the states an archive leaves. */
    private static final Set<ListingState> STATES_BEFORE = Set.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED,
            ListingState.PAUSED, ListingState.URGENTLY_UNPUBLISHED);

    public ArchiveRecord {
        if (listingId == null || reasonGroup == null || archivedAt == null || stateBefore == null) {
            throw new IllegalArgumentException("an archive names its listing, group, time and state before");
        }
        if (!STATES_BEFORE.contains(stateBefore)) {
            throw new IllegalArgumentException("an archive leaves an unarchived state");
        }
        if (reasonGroup.bySystem() != (archivedByOrNull == null)) {
            throw new IllegalArgumentException("a person's archive has its actor; the system's has none");
        }
        if (reasonGroup.bySystem() && noteOrNull != null) {
            throw new IllegalArgumentException("the system writes no archive note");
        }
    }

    /** A person's archive with one of the four person groups, the note or none and the actor. */
    public static ArchiveRecord byPerson(String listingId, ArchiveReasonGroup reasonGroup, StopNote noteOrNull,
                                         String archivedBy, Instant archivedAt, ListingState stateBefore) {
        return new ArchiveRecord(listingId, reasonGroup, noteOrNull, archivedBy, archivedAt, stateBefore);
    }

    /** listing-publish US-9 AC-1: the system's archive of a listing whose agreement ended; no actor, no note. */
    public static ArchiveRecord bySystem(String listingId, Instant archivedAt, ListingState stateBefore) {
        return new ArchiveRecord(listingId, ArchiveReasonGroup.AGREEMENT_ENDED, null, null, archivedAt, stateBefore);
    }

    /** listing BR-2: the note never reaches a log through this text. */
    @Override
    public String toString() {
        return "ArchiveRecord[" + listingId + "]";
    }
}
