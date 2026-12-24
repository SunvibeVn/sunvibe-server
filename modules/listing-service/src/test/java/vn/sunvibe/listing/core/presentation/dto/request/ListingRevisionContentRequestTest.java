package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.text.Normalizer;
import java.time.Duration;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The title and the description of a save at the edge (listing-publish BR-2; E06-S2 spec E06S2-D4), read as
 * {@code ListingExceptionHandler.handleInvalidBody} reads them: by field.
 */
class ListingRevisionContentRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final Set<String> ACCEPTED = Set.of();
    private static final Set<String> TITLE = Set.of("title");
    private static final Set<String> DESCRIPTION = Set.of("description");

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    /** A letter typed as two, three or four characters counts once, up to the longest text as sent. */
    @Test
    void texts_atTheirMaximumTypedDecomposed_accepted() {
        for (String letter : new String[]{"\u00E9", "\u1ED9", "\u1F82"}) {
            assertEquals(ACCEPTED, refusedTitle(decomposed(letter.repeat(90))));
            assertEquals(TITLE, refusedTitle(decomposed(letter.repeat(91))));
            assertEquals(ACCEPTED, refusedDescription(decomposed(letter.repeat(3000))));
            assertEquals(DESCRIPTION, refusedDescription(decomposed(letter.repeat(3001))));
        }
    }

    /** The space around a text does not count, but the text as sent has its own bound. */
    @Test
    void texts_spaceAround_acceptedUpToTheBoundAsSent() {
        assertEquals(ACCEPTED, refusedTitle(" ".repeat(270) + "a".repeat(90)));
        assertEquals(TITLE, refusedTitle(" ".repeat(271) + "a".repeat(90)));
        assertEquals(ACCEPTED, refusedTitle(" ".repeat(360)));
        assertEquals(TITLE, refusedTitle(" ".repeat(361)));
        assertEquals(ACCEPTED, refusedDescription(" ".repeat(9000) + "a".repeat(3000)));
        assertEquals(DESCRIPTION, refusedDescription(" ".repeat(9001) + "a".repeat(3000)));
        assertEquals(DESCRIPTION, refusedDescription("\r\n".repeat(6001)));
    }

    @Test
    void texts_farTooLong_refusedOnTheField() {
        assertEquals(TITLE, refusedTitle("a".repeat(100_000)));
        assertEquals(DESCRIPTION, refusedDescription("a".repeat(100_000)));
    }

    /** The length is checked before a text is normalized; the limit is generous for a slow machine. */
    @Test
    void texts_farTooLongDecomposed_refusedInTime() {
        String text = "a" + "\u0301".repeat(100_000) + "\u0323".repeat(100_000);

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(TITLE, refusedTitle(text)));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(DESCRIPTION, refusedDescription(text)));
    }

    /**
     * listing-search E07-S9 spec 4.3 (E07S9-D4): a request without the free hours, as a screen loaded before the release
     * sends it, or with null for it, is accepted; every other yes-feature keeps its rule.
     */
    @Test
    void features_flexibleHoursAbsentOrNull_accepted() {
        String others = """
                "furnishing":null,"airConditioner":false,"waterHeater":false,"fridge":false,"washingMachine":null,
                "kitchen":null,"balcony":false,"elevator":false,"motorbikeParking":false,"carParking":false,
                "internet":false,"pets":null""";

        assertEquals(ACCEPTED, refusedFeatures(others + ",\"noSharedLandlord\":false"));
        assertEquals(ACCEPTED, refusedFeatures(others + ",\"noSharedLandlord\":false,\"flexibleHours\":null"));
        assertEquals(ACCEPTED, refusedFeatures(others + ",\"noSharedLandlord\":false,\"flexibleHours\":true"));
        assertEquals(Set.of("features.noSharedLandlord"), refusedFeatures(others + ",\"flexibleHours\":true"));
    }

    private static Set<String> refusedFeatures(String features) {
        return refused(JsonMapper.builder().build().readValue("{\"dataVersion\":3,\"title\":null,\"description\":null,"
                + "\"features\":{" + features + "}}", ListingRevisionContentRequest.class));
    }

    private static String decomposed(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD);
    }

    private static Set<String> refusedTitle(String title) {
        return refused(title, null);
    }

    private static Set<String> refusedDescription(String description) {
        return refused(null, description);
    }

    private static Set<String> refused(String title, String description) {
        ListingFeaturesInput features = new ListingFeaturesInput("FULL", true, true, true, "PRIVATE", "SHARED", true,
                true, true, true, true, "ALLOWED", true, true);
        return refused(new ListingRevisionContentRequest(3L, title, description, features));
    }

    private static Set<String> refused(ListingRevisionContentRequest request) {
        Set<String> fields = new TreeSet<>();
        for (ConstraintViolation<?> violation : VALIDATOR.validate(request)) {
            fields.add(violation.getPropertyPath().toString());
        }
        return fields;
    }
}
