package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.service.ListingCodeNormalizer.Kind;
import vn.sunvibe.listing.core.application.service.ListingCodeNormalizer.Normalized;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The one reading of a typed text or a public link (listing-detail E07-S15b spec section 4.1, E07S15b-D2; LK-2, LK-7):
 * every spelling of a code reads as that code, a link reads as the code at the end of its last segment, an {@code SV}
 * code is an owner request, and anything else is malformed. But for the case of a to z, no character is mapped to
 * another.
 */
class ListingCodeNormalizerTest {

    private static final String CODE = "TD-7K3M-Q9TX";
    private static final Normalized FOUND = new Normalized(Kind.LISTING_CODE, CODE);
    private static final Normalized MALFORMED = new Normalized(Kind.MALFORMED, null);
    private static final Normalized OWNER_REQUEST = new Normalized(Kind.OWNER_REQUEST_CODE, null);

    @Test
    void normalize_spellingsOfOneCode_listingCode() {
        assertEach(FOUND, "TD-7K3M-Q9TX", "td-7k3m-q9tx", "td7k3m q9tx", " TD 7K3M Q9TX ", "TD-7K3M\tQ9TX",
                "7K3M-Q9TX", "7k3mq9tx");
    }

    @Test
    void normalize_publicLinks_codeOfLastSegment() {
        assertEach(FOUND,
                "https://sunvibe.vn/properties/can-ho-chung-cu-phuong-hai-chau-td-7k3m-q9tx",
                "https://sunvibe.vn/properties/can-ho-chung-cu-phuong-hai-chau-td-7k3m-q9tx?utm=x",
                "https://sunvibe.vn/properties/can-ho-chung-cu-phuong-hai-chau-td-7k3m-q9tx#top",
                "https://sunvibe.vn/properties/can-ho-chung-cu-phuong-hai-chau-td-7k3m-q9tx/",
                "https://sunvibe.vn/properties/can-ho-chung-cu-phuong-hai-chau-td-7k3m-q9tx?ref=td-2222-2222",
                "/properties/td-7k3m-q9tx",
                "http://staging.example.test/x/nha-td-7k3m-q9tx");
        assertEach(MALFORMED,
                "https://sunvibe.vn/properties/td-7k3m-q9tx/extra",
                "https://sunvibe.vn/properties/",
                "TD/7K3M/Q9TX",
                "https://sunvibe.vn/properties/xtd-7k3m-q9tx");
    }

    @Test
    void normalize_enDashSeparator_listingCode() {
        assertEach(FOUND, "TD\u20137K3M\u2013Q9TX");
    }

    @Test
    void normalize_eightAfterTd_tdKept() {
        assertEach(new Normalized(Kind.LISTING_CODE, "TD-TD23-4567"), "TDTD234567", "TD234567");
    }

    @Test
    void normalize_charactersOutsideAlphabetOrLength_malformed() {
        assertEach(MALFORMED, "TD-7K3M-Q9TO", "TD-7K3M-Q9TI", "TD-7K3M-Q9T0", "TD-7K3M-Q9T1", "TD-7K3M-Q9T",
                "TD-7K3M-Q9TX1", "7K3M-Q9TXY", "TD-7K3M-Q9TX\u0000", "TD-7K3M\tQ9TX!", "", "   ", null);
    }

    /** SV-379 (3), LK-2: the capitals of the long s, the sharp s and the ligature st are letters of the alphabet. */
    @Test
    void normalize_letterOutsideAsciiWithAsciiCapital_malformed() {
        assertEach(MALFORMED, "TD-7K3M-Q9T\u017F", "TD-7K3M-Q9\u00DF", "TD-7K3M-Q9\uFB06", "\u017FV22222222",
                "https://sunvibe.vn/properties/nha-td-7k3m-q9t\u017F");
    }

    @Test
    void normalize_ownerRequestCode_ownerRequestNoCode() {
        assertEach(OWNER_REQUEST, "SV-2222-2222", "sv 2222 2222", "SV22222222");
        assertEach(MALFORMED, "SV-2222-222");
    }

    private static void assertEach(Normalized expected, String... texts) {
        List<String> each = Arrays.asList(texts);
        assertAll(each.stream().map(text -> () -> assertEquals(expected, ListingCodeNormalizer.normalize(text),
                String.valueOf(text))));
    }
}
