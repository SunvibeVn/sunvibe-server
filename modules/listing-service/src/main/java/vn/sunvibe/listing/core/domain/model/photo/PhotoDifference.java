package vn.sunvibe.listing.core.domain.model.photo;

import java.util.List;
import java.util.Objects;

/**
 * Value Object - what a revision changes in the photos of the live revision (listing-publish US-4 AC-2, BR-7; E06-S13
 * spec 4.8).
 *
 * @param added        in the asked revision only, in its order
 * @param removed      in the live revision only, in its order
 * @param coverChanged another cover, or a cover on one side only
 * @param orderChanged the photos both hold stand in another order; a photo added or taken out moves no other
 */
public record PhotoDifference(List<String> added, List<String> removed, boolean coverChanged, boolean orderChanged) {

    public PhotoDifference {
        added = List.copyOf(added);
        removed = List.copyOf(removed);
    }

    public static PhotoDifference between(PhotoArrangement live, PhotoArrangement asked) {
        return new PhotoDifference(without(asked, live), without(live, asked),
                !Objects.equals(live.coverPhotoIdOrNull(), asked.coverPhotoIdOrNull()),
                !inBoth(live, asked).equals(inBoth(asked, live)));
    }

    /** The two revisions show the same photos in the same order with the same cover, or none. */
    public boolean isEmpty() {
        return added.isEmpty() && removed.isEmpty() && !coverChanged && !orderChanged;
    }

    private static List<String> without(PhotoArrangement side, PhotoArrangement other) {
        return side.photoIds().stream().filter(photoId -> !other.photoIds().contains(photoId)).toList();
    }

    private static List<String> inBoth(PhotoArrangement side, PhotoArrangement other) {
        return side.photoIds().stream().filter(other.photoIds()::contains).toList();
    }
}
