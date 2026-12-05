package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The URL words of a listing (listing-detail BR-7; E07-S1 spec E07S1-D3, D4): the D-47 type name, "{n} phòng ngủ" and
 * "{Phường|Xã|Đặc khu} {ward}", folded to lower-case ASCII words joined by single dashes; never any free text.
 */
class ListingUrlWordsTest {

    @Test
    void of_apartmentTwoBedroomsWard_briefExample() {
        assertEquals("can-ho-chung-cu-2-phong-ngu-phuong-hai-chau",
                ListingUrlWords.of("APARTMENT", 2, "WARD", "Hải Châu").value());
    }

    @Test
    void of_houseWithoutBedroomCount_briefExample() {
        assertEquals("nha-nguyen-can-phuong-hai-chau", ListingUrlWords.of("HOUSE", null, "WARD", "Hải Châu").value());
    }

    /** The six D-47 type names (E07S1-D3), each folded on its own. */
    @Test
    void of_everyType_itsFoldedName() {
        assertAll(
                () -> assertEquals("nha-nguyen-can", ListingUrlWords.of("HOUSE", null, null, null).value()),
                () -> assertEquals("toa-nha-toa-can-ho", ListingUrlWords.of("WHOLE_BUILDING", null, null, null).value()),
                () -> assertEquals("villa", ListingUrlWords.of("VILLA", null, null, null).value()),
                () -> assertEquals("homestay", ListingUrlWords.of("HOMESTAY", null, null, null).value()),
                () -> assertEquals("condotel-can-ho-khach-san",
                        ListingUrlWords.of("CONDOTEL", null, null, null).value()),
                () -> assertEquals("can-ho-chung-cu", ListingUrlWords.of("APARTMENT", null, null, null).value()));
    }

    /** The three ward kinds: "Phường", "Xã", "Đặc khu" (E07S1-D3). */
    @Test
    void of_everyWardKind_itsWord() {
        assertAll(
                () -> assertEquals("xa-hoa-vang", ListingUrlWords.of(null, null, "COMMUNE", "Hòa Vang").value()),
                () -> assertEquals("dac-khu-hoang-sa",
                        ListingUrlWords.of(null, null, "SPECIAL_ZONE", "Hoàng Sa").value()),
                () -> assertEquals("phuong-dong-da", ListingUrlWords.of(null, null, "WARD", "Đống Đa").value()));
    }

    /** E07S1-D4: a recorded 0 bedrooms is a value, carried in the words. */
    @Test
    void of_zeroBedrooms_isAValue() {
        assertEquals("can-ho-chung-cu-0-phong-ngu", ListingUrlWords.of("APARTMENT", 0, null, null).value());
    }

    @Test
    void of_nothingGiven_empty() {
        assertEquals("", ListingUrlWords.of(null, null, null, null).value());
    }

    @Test
    void of_folding_runsToOneDashNoEdgeDash() {
        assertEquals("phuong-ben-nghe-q-1-moi",
                ListingUrlWords.of(null, null, "WARD", "Bến Nghé / Q.1 (mới).").value());
    }

    /** E07S1-D3: an unknown type or ward kind fails closed. */
    @Test
    void of_unknownTypeOrKind_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> ListingUrlWords.of("CASTLE", 1, null, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> ListingUrlWords.of(null, 1, "DISTRICT", "X")));
    }

    /** Spec 5.1: the ward kind and name are both given or both absent. */
    @Test
    void of_kindWithoutNameOrNameWithoutKind_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> ListingUrlWords.of(null, null, "WARD", null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> ListingUrlWords.of(null, null, null, "Hải Châu")));
    }

    @Test
    void of_negativeBedrooms_refused() {
        assertThrows(IllegalArgumentException.class, () -> ListingUrlWords.of("HOUSE", -1, null, null));
    }

    /** Spec A-5: the value is lower-case ASCII letters and digits joined by single dashes, or empty. */
    @Test
    void new_valueOutsideThePattern_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new ListingUrlWords("Can-Ho")),
                () -> assertThrows(IllegalArgumentException.class, () -> new ListingUrlWords("can--ho")),
                () -> assertThrows(IllegalArgumentException.class, () -> new ListingUrlWords("-can")),
                () -> assertThrows(IllegalArgumentException.class, () -> new ListingUrlWords(null)));
    }
}
