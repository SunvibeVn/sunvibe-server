package vn.sunvibe.listing.core.domain.model.photo;

import java.util.List;
import java.util.Objects;

/**
 * What a submission and a Draft's read need of the revision's photos (listing-publish US-2 AC-4; E06-S13 spec 3.3,
 * 5.1): how many are live, how many of those are not READY (waiting for their file, being checked, refused or failed),
 * whether one of them is the cover, and the captions of those whose bytes arrived, whatever their processing made of
 * them, in the order the photos were added. Such a photo is always live, so there are never more captions than live
 * photos.
 */
public record DraftPhotos(int liveCount, int notReadyCount, boolean coverChosen, List<String> receivedCaptions) {

    /** A revision without photos. */
    public static final DraftPhotos NONE = new DraftPhotos(0, 0, false, List.of());

    public DraftPhotos {
        if (liveCount < 0 || receivedCaptions == null || receivedCaptions.stream().anyMatch(Objects::isNull)
                || receivedCaptions.size() > liveCount) {
            throw new IllegalArgumentException("a revision's photos are counted, with at most one caption each");
        }
        if (notReadyCount < 0 || notReadyCount > liveCount || (coverChosen && liveCount == 0)) {
            throw new IllegalArgumentException("the photos not ready and the cover are among the live photos");
        }
        receivedCaptions = List.copyOf(receivedCaptions);
    }

    /** listing-publish E06-S11 S11-AC-7: a caption never reaches a log through this text. */
    @Override
    public String toString() {
        return "DraftPhotos[liveCount=" + liveCount + ", notReadyCount=" + notReadyCount + ", coverChosen=" + coverChosen
                + ", receivedCaptions=hidden]";
    }
}
