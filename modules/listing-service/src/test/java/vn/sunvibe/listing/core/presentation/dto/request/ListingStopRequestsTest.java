package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.presentation.validation.StorableReviewNote;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The shape of the four stop requests at the edge (listing-publish E06-S8 spec section 4, E06S8-D3; plan E06S8-P5, P9):
 * every broken shape answers violations on its one field, read as {@code ListingExceptionHandler.handleInvalidBody}
 * reads them (one entry per field); a note that normalizes to none, white space of every kind included, is the note's
 * entry; a note over the edge bound is left to the size and storable rules; the text names no group and no note.
 */
class ListingStopRequestsTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final String NOTE = "Chủ nhà xin hoãn đến tháng sau";
    private static final String LONG = "a".repeat(4001);

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void requests_constraints_entriesPerField() {
        Map<String, Object> cases = new LinkedHashMap<>();
        cases.put("pause valid", new ListingPauseRequest(3L, "OWNER_DEFERRAL", NOTE));
        cases.put("pause no dataVersion", new ListingPauseRequest(null, "OTHER", NOTE));
        cases.put("pause negative dataVersion", new ListingPauseRequest(-1L, "OTHER", NOTE));
        cases.put("pause no group", new ListingPauseRequest(3L, null, NOTE));
        cases.put("pause group of the takedown", new ListingPauseRequest(3L, "COMPLAINT", NOTE));
        cases.put("pause no note", new ListingPauseRequest(3L, "OTHER", null));
        cases.put("pause blank note", new ListingPauseRequest(3L, "OTHER", "   "));
        cases.put("pause long note", new ListingPauseRequest(3L, "OTHER", LONG));
        cases.put("pause control character", new ListingPauseRequest(3L, "OTHER", "Ghi \u0007 chú"));
        cases.put("resumption valid", new ListingResumptionRequest(0L));
        cases.put("resumption no dataVersion", new ListingResumptionRequest(null));
        cases.put("resumption negative dataVersion", new ListingResumptionRequest(-1L));
        cases.put("takedown valid", new ListingTakedownRequest(3L, "SERIOUS_DATA_ERROR", NOTE));
        cases.put("takedown no dataVersion", new ListingTakedownRequest(null, "COMPLAINT", NOTE));
        cases.put("takedown no group", new ListingTakedownRequest(3L, null, NOTE));
        cases.put("takedown group of the pause", new ListingTakedownRequest(3L, "OTHER", NOTE));
        cases.put("takedown blank note", new ListingTakedownRequest(3L, "COMPLAINT", "\r\n\t"));
        cases.put("takedown long note", new ListingTakedownRequest(3L, "COMPLAINT", LONG));
        cases.put("reinstatement valid", new ListingReinstatementRequest(3L, NOTE));
        cases.put("reinstatement negative dataVersion", new ListingReinstatementRequest(-1L, NOTE));
        cases.put("reinstatement no note", new ListingReinstatementRequest(3L, null));
        cases.put("reinstatement blank note", new ListingReinstatementRequest(3L, "   "));
        cases.put("reinstatement long note", new ListingReinstatementRequest(3L, LONG));
        Map<String, List<String>> expected = new LinkedHashMap<>();
        cases.keySet().forEach(name -> expected.put(name, name.endsWith("valid") ? List.of()
                : name.contains("dataVersion") ? List.of("dataVersion")
                : name.contains("group") ? List.of("reasonGroup") : List.of("note")));

        Map<String, List<String>> found = new LinkedHashMap<>();
        cases.forEach((name, request) -> found.put(name, fields(request)));

        assertEquals(List.of(), found.get("pause valid"), "the first valid body");
        assertEquals(expected, found);
    }

    @Test
    void requests_noteOfUnicodeSpacesOnly_oneNoteEntry() {
        for (String spaces : List.of("\u00A0", "\u3000 ")) {
            assertEquals(List.of("note"), fields(new ListingPauseRequest(3L, "OTHER", spaces)), "pause");
            assertEquals(List.of("note"), fields(new ListingTakedownRequest(3L, "COMPLAINT", spaces)), "takedown");
            assertEquals(List.of("note"), fields(new ListingReinstatementRequest(3L, spaces)), "reinstatement");
        }
        String longFromSpace = "\u00A0" + "a".repeat(4000);

        assertEquals(4001, longFromSpace.length());
        assertEquals(Set.of(Size.class.getSimpleName(), StorableReviewNote.class.getSimpleName()),
                constraints(new ListingPauseRequest(3L, "OTHER", longFromSpace)));
    }

    @Test
    void requests_toStringNamesNoGroupOrNote() {
        List<Object> requests = List.of(new ListingPauseRequest(3L, "CONTENT_EDIT", "SECRET-NOTE"),
                new ListingResumptionRequest(3L), new ListingTakedownRequest(3L, "SUSPECTED_FRAUD", "SECRET-NOTE"),
                new ListingReinstatementRequest(3L, "SECRET-NOTE"));

        for (Object request : requests) {
            String text = request.toString();
            assertEquals(request.getClass().getSimpleName() + "[hidden]", text);
            assertFalse(text.contains("SECRET-NOTE"), text);
            assertFalse(text.contains("CONTENT_EDIT") || text.contains("SUSPECTED_FRAUD"), text);
        }
    }

    /** The entries of the 400: each violation's property, once, sorted. */
    private static List<String> fields(Object request) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        return List.copyOf(violations.stream().map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    /** The simple names of the constraints a request breaks. */
    private static Set<String> constraints(Object request) {
        return VALIDATOR.validate(request).stream()
                .map(violation -> violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName())
                .collect(Collectors.toSet());
    }
}
