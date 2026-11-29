package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;

import java.time.Instant;
import java.util.List;

/**
 * The open takedown marks of a listing (listing-publish BR-7, BR-12, US-1 AC-6, US-4 AC-2; E06-S9 spec E06S9-D10, D12):
 * their count, the one an approval checks, and, only for a viewer who may read reviews ({@code detailsShown}), each mark's
 * earlier listing code, the takedown's group, private note, time and the display name of who took it down (null when
 * the directory names nobody), in (taken-down time, takedown id) order. No user id. The text names counts only.
 */
public record TakedownMarksView(int count, boolean detailsShown, List<Mark> marks) {

    public TakedownMarksView {
        marks = List.copyOf(marks);
    }

    @Override
    public String toString() {
        return "TakedownMarksView[" + count + ", " + detailsShown + "]";
    }

    /** One mark: the earlier listing's code and its takedown. The text names no note or name. */
    public record Mark(String listingCode, TakedownReasonGroup reasonGroup, String note, Instant takenDownAt,
                       String takenDownByNameOrNull) {

        @Override
        public String toString() {
            return "Mark[" + reasonGroup + ", " + takenDownAt + "]";
        }
    }
}
