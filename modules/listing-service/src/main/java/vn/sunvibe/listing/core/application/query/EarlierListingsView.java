package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;

import java.time.Instant;
import java.util.List;

/**
 * The listings a reviewer weighs beside a listing (listing-publish BR-7, US-4 AC-2; E06-S9 spec E06S9-D12): the earlier
 * listings of its unit and mode, newest first, at most 20, with their effective state, archive and newest takedowns; and
 * the listings of the property's other units that are urgently unpublished or left an open mark, newest listing id first,
 * at most 20, each with its unit code and open takedown. No listing id, user id or agreement id. The text names counts
 * only.
 */
public record EarlierListingsView(List<Entry> earlier, boolean hasMoreEarlier, List<Entry> otherUnits,
                                  boolean hasMoreOtherUnits) {

    public EarlierListingsView {
        earlier = List.copyOf(earlier);
        otherUnits = List.copyOf(otherUnits);
    }

    @Override
    public String toString() {
        return "EarlierListingsView[" + earlier.size() + ", " + hasMoreEarlier + ", " + otherUnits.size() + ", "
                + hasMoreOtherUnits + "]";
    }

    /**
     * One listing: its code, its unit's code (only for another unit), its effective state, its archive (null unless it
     * reads as archived) and its takedowns, newest first, with whether more were left out.
     */
    public record Entry(String code, String unitCodeOrNull, ListingState state, Archive archiveOrNull,
                        List<Takedown> takedowns, boolean moreTakedowns) {

        public Entry {
            takedowns = List.copyOf(takedowns);
        }

        @Override
        public String toString() {
            return "Entry[" + code + ", " + state + ", " + takedowns.size() + "]";
        }
    }

    /** An archive by the archive read's rules (E06S9-D12): its group and stored time, each null when nobody recorded it. */
    public record Archive(ArchiveReasonGroup reasonGroupOrNull, Instant archivedAtOrNull) {

        @Override
        public String toString() {
            return "Archive[" + reasonGroupOrNull + "]";
        }
    }

    /**
     * One takedown: its group, private note, time, the display name of who took it down (null when the directory names
     * nobody), whether a reinstatement closed it and whether an approval handled it as a mark. The text names no note or
     * name.
     */
    public record Takedown(TakedownReasonGroup reasonGroup, String note, Instant takenDownAt,
                           String takenDownByNameOrNull, boolean reinstated, boolean markHandled) {

        @Override
        public String toString() {
            return "Takedown[" + reasonGroup + ", " + takenDownAt + ", " + reinstated + ", " + markHandled + "]";
        }
    }
}
