package vn.sunvibe.listing.core.presentation.validation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The caption constraint of the photo request (listing-publish BR-2, US-3 AC-2; E06-S11 spec 4.1): the stored form
 * counts, in code points, on one line and without a control or format character.
 */
class StorableListingCaptionTest {

    private static final String EMOJI = "\uD83C\uDFE0";

    private final StorableListingCaption.Validator validator = new StorableListingCaption.Validator();

    @Test
    void isValid_hundredEmojiCodePoints_valid() {
        assertTrue(validator.isValid(EMOJI.repeat(100), null));
        assertTrue(validator.isValid("  " + EMOJI.repeat(100) + " \n", null), "the stored form is trimmed");
    }

    @Test
    void isValid_hundredOneCodePoints_invalid() {
        assertFalse(validator.isValid(EMOJI.repeat(101), null));
        assertFalse(validator.isValid("a".repeat(101), null));
    }

    @Test
    void isValid_nulOrLineBreak_invalid() {
        for (String text : List.of("a\u0000b", "a\nb", "a\r\nb", "a\tb", "a\u200Bb")) {
            assertFalse(validator.isValid(text, null), "code point " + text.codePointAt(1));
        }
    }

    @Test
    void isValid_null_valid() {
        assertTrue(validator.isValid(null, null));
        assertTrue(validator.isValid("   ", null), "blank is no caption");
    }
}
