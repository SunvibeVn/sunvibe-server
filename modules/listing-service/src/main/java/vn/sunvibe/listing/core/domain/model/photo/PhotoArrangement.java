package vn.sunvibe.listing.core.domain.model.photo;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * Value Object - the photos of a revision in the Sale's order and which of them is the cover (listing-publish US-3 AC-4,
 * BR-5; E06-S13 spec 5.1). The cover may be none yet; without a photo there is none.
 */
public record PhotoArrangement(List<String> photoIds, String coverPhotoIdOrNull) {

    public PhotoArrangement {
        if (photoIds == null || photoIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("an arrangement needs the ids of its photos");
        }
        photoIds = List.copyOf(photoIds);
        if (new HashSet<>(photoIds).size() != photoIds.size()) {
            throw new IllegalArgumentException("an arrangement names each photo once");
        }
        if (coverPhotoIdOrNull != null && !photoIds.contains(coverPhotoIdOrNull)) {
            throw new IllegalArgumentException("the cover is one of the arranged photos");
        }
    }
}
