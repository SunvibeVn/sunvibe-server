package vn.sunvibe.listing.core.domain.policy.photo;

import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

/**
 * Whether the unit's current photo permission allows a photo (listing-publish US-3 AC-1, BR-5; E06-S11 spec 5.2, N-9):
 * every photo needs the interior permission, and one of the outside needs the exterior part too.
 */
public final class PhotoPermissionPolicy {

    private PhotoPermissionPolicy() {
    }

    public static boolean mayUpload(boolean interiorPhotos) {
        return interiorPhotos;
    }

    public static boolean mayUseLabel(SpaceLabel label, boolean exteriorPhotos) {
        return label != SpaceLabel.EXTERIOR || exteriorPhotos;
    }
}
