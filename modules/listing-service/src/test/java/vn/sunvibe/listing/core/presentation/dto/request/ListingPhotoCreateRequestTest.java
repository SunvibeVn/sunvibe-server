package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The body of the photo create at the edge (listing-publish US-3 AC-2, BR-5; E06-S11 spec 4.1): every property present,
 * every broken rule answered on its own property, and a text that names no caption.
 */
class ListingPhotoCreateRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> LABELS = List.of("LIVING_ROOM", "BEDROOM", "KITCHEN", "BATHROOM", "BALCONY",
            "COMMON_AREA", "EXTERIOR", "OTHER");

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void validate_validBodies_noViolation() {
        assertEquals(List.of(), violatedFields(validBody()));
        for (String label : LABELS) {
            assertEquals(List.of(), violatedFields(validBody().put("spaceLabel", label)), label);
        }
        assertEquals(List.of(), violatedFields(validBody().putNull("caption")));
        assertEquals(List.of(), violatedFields(validBody().put("caption", "   ")));
        assertEquals(List.of(), violatedFields(validBody().put("sizeBytes", 1)));
        assertEquals(List.of(), violatedFields(validBody().put("sizeBytes", 20_971_520)));
        assertEquals(List.of(), violatedFields(validBody().put("photographerId", "a-B".repeat(21) + "9")));
        assertEquals(List.of(), violatedFields(validBody().put("capturedOn", "2028-02-29")));
    }

    @Test
    void validate_eachFieldRule_violationNamesField() {
        Map<String, List<Object>> broken = new LinkedHashMap<>();
        broken.put("uploadKey", values("", "0".repeat(25) + "a", "0".repeat(25), "0".repeat(27),
                "0".repeat(25) + "I", "0".repeat(25) + "L", "0".repeat(25) + "O", "0".repeat(25) + "U",
                "0".repeat(25) + "-", null));
        broken.put("photographerId", values("", "   ", "a".repeat(65), "a_b", "a b", "ă", "a\n", null));
        broken.put("capturedOn", values("", "2026-13-01", "2026-02-29", "2026-2-9", "20260209", "09/02/2026",
                "2026-02-09T00:00:00", "+12026-02-09", "today", null));
        broken.put("spaceLabel", values("", "bedroom", "GARDEN", "1", null));
        broken.put("caption", values("a".repeat(101), "two\nlines", "nul\u0000", "zero\u200Bwidth"));
        broken.put("takenAtUnit", values(false, null));
        broken.put("unitUnoccupied", values(false, null));
        broken.put("takenWhilePermitted", values(false, null));
        broken.put("sizeBytes", values(0, -1, 20_971_521, Long.MAX_VALUE, null));
        broken.put("contentSha256", values("", "A".repeat(64), "a".repeat(63), "a".repeat(65), "g".repeat(64), null));

        broken.forEach((field, values) -> values.forEach(value -> assertEquals(List.of(field),
                violatedFields(validBody().set(field, JSON.valueToTree(value))), field + " = " + value)));
    }

    @Test
    void json_missingProperty_refused() {
        List<String> properties = List.copyOf(validBody().propertyNames());
        assertEquals(10, properties.size());
        for (String property : properties) {
            ObjectNode body = validBody();
            body.remove(property);

            assertThrows(JacksonException.class, () -> read(body), property);
        }

        ListingPhotoCreateRequest request = read(validBody().put("status", "RECEIVED"));
        assertEquals("Phòng ngủ", request.caption(), "an unknown property is ignored");
    }

    @Test
    void toString_hidesCaption() {
        String text = read(validBody()).toString();

        assertEquals("ListingPhotoCreateRequest[hidden]", text);
        assertFalse(text.contains("Phòng"), text);
    }

    private static ObjectNode validBody() {
        return JSON.createObjectNode()
                .put("uploadKey", "0".repeat(25) + "Z")
                .put("photographerId", "01JSTAFF000000000000000001")
                .put("capturedOn", "2026-12-20")
                .put("spaceLabel", "BEDROOM")
                .put("caption", "Phòng ngủ")
                .put("takenAtUnit", true)
                .put("unitUnoccupied", true)
                .put("takenWhilePermitted", true)
                .put("sizeBytes", 1_234)
                .put("contentSha256", "a".repeat(64));
    }

    private static ListingPhotoCreateRequest read(ObjectNode body) {
        return JSON.treeToValue(body, ListingPhotoCreateRequest.class);
    }

    /** The entries of the 400: each violation's property, once, sorted. */
    private static List<String> violatedFields(ObjectNode body) {
        return List.copyOf(VALIDATOR.validate(read(body)).stream()
                .map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    private static List<Object> values(Object... values) {
        List<Object> list = new ArrayList<>();
        for (Object value : values) {
            list.add(value);
        }
        return list;
    }
}
