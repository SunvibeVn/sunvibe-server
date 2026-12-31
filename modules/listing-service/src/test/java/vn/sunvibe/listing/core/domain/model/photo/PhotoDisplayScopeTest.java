package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which space labels the photo permission covers (listing-publish BR-5, SV-524; E06-S14 spec 3.1). */
class PhotoDisplayScopeTest {

    /** Either item can be on while the other is off, and neither answers for the other's labels. */
    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void covers_eachLabelAndScope_exteriorAsksExteriorRestInterior(boolean interior, boolean exterior) {
        PhotoDisplayScope scope = new PhotoDisplayScope(interior, exterior);

        for (SpaceLabel label : SpaceLabel.values()) {
            assertEquals(label == SpaceLabel.EXTERIOR ? exterior : interior, scope.covers(label), label.name());
        }
        assertEquals(!interior && !exterior, scope.coversNothing());
    }

    @Test
    void none_noItem_coversNothing() {
        assertEquals(new PhotoDisplayScope(false, false), PhotoDisplayScope.NONE);
    }
}
