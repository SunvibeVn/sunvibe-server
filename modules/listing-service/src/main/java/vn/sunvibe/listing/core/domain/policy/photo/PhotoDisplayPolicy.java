package vn.sunvibe.listing.core.domain.policy.photo;

import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.model.photo.ShownPhoto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Which of a revision's photos a page shows, and what it says about them (listing-publish BR-5; E06-S14 spec 3.1). The
 * public read and the staff preview use the same rule, each on the photos it may show at all.
 */
public final class PhotoDisplayPolicy {

    private PhotoDisplayPolicy() {
    }

    /**
     * The photos the permission covers, in the order given, with exactly one cover: the approved one when it is shown,
     * otherwise the first.
     */
    public static List<ShownPhoto> shown(List<ShownPhoto> inOrder, PhotoDisplayScope scope) {
        List<ShownPhoto> covered = inOrder.stream().filter(photo -> scope.covers(photo.label())).toList();
        int cover = 0;
        for (int index = 0; index < covered.size(); index++) {
            if (covered.get(index).cover()) {
                cover = index;
                break;
            }
        }
        List<ShownPhoto> shown = new ArrayList<>(covered.size());
        for (int index = 0; index < covered.size(); index++) {
            shown.add(covered.get(index).withCover(index == cover));
        }
        return List.copyOf(shown);
    }

    /** The day the page names for its photos (KT-4): the earliest one of those it shows, none without a photo. */
    public static LocalDate takenOnOrNull(List<ShownPhoto> shown) {
        return shown.stream().map(ShownPhoto::capturedOn).min(LocalDate::compareTo).orElse(null);
    }
}
