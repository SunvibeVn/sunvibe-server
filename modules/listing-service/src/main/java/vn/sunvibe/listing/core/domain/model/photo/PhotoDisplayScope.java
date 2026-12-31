package vn.sunvibe.listing.core.domain.model.photo;

/**
 * Which photos the unit's photo permission lets the public see now (listing-publish BR-5, SV-524; E06-S14 spec 3.1): the
 * two items of the agreement, each of which can be on while the other is off.
 */
public record PhotoDisplayScope(boolean interior, boolean exterior) {

    /** No photo: no permission, or none that could be read. */
    public static final PhotoDisplayScope NONE = new PhotoDisplayScope(false, false);

    /** A photo of the outside asks the exterior item, every other one the interior item. */
    public boolean covers(SpaceLabel label) {
        return label == SpaceLabel.EXTERIOR ? exterior : interior;
    }

    public boolean coversNothing() {
        return !interior && !exterior;
    }
}
