package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which photos the unit's photo permission allows (listing-publish US-3 AC-1, BR-5; E06-S11 spec 5.2, N-9). */
class PhotoPermissionPolicyTest {

    @Test
    void mayUpload_interiorFlag_decides() {
        assertTrue(PhotoPermissionPolicy.mayUpload(true));
        assertFalse(PhotoPermissionPolicy.mayUpload(false));
    }

    @ParameterizedTest
    @EnumSource(SpaceLabel.class)
    void mayUseLabel_exteriorNeedsExteriorFlag_otherSevenDoNot(SpaceLabel label) {
        assertTrue(PhotoPermissionPolicy.mayUseLabel(label, true));
        assertEquals(label != SpaceLabel.EXTERIOR, PhotoPermissionPolicy.mayUseLabel(label, false));
        assertEquals(8, SpaceLabel.values().length);
    }
}
