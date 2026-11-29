package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The shape of the archive request at the edge (listing-publish E06-S9 spec section 4.1, E06S9-D3; plan E06S9-P5): each
 * broken shape answers violations on its one field, read as {@code ListingExceptionHandler.handleInvalidBody} reads them
 * (one entry per field); the system's group is not a person's; the note is optional, blank is none; the text names no
 * group and no note.
 */
class ListingArchiveRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final String NOTE = "Căn đã cho thuê qua người quen.";
    private static final String SMILE = new String(Character.toChars(0x1F600));

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void validate_entries_versionGroupNote() {
        Map<String, ListingArchiveRequest> cases = new LinkedHashMap<>();
        cases.put("no dataVersion", new ListingArchiveRequest(null, "OTHER", NOTE));
        cases.put("negative dataVersion", new ListingArchiveRequest(-1L, "OTHER", NOTE));
        cases.put("no group", new ListingArchiveRequest(3L, null, NOTE));
        cases.put("the system's group", new ListingArchiveRequest(3L, "AGREEMENT_ENDED", NOTE));
        cases.put("an unknown group", new ListingArchiveRequest(3L, "SOLD", NOTE));
        cases.put("a note of 4,001 units", new ListingArchiveRequest(3L, "OTHER", "a".repeat(4001)));
        cases.put("a note of 1,001 code points", new ListingArchiveRequest(3L, "OTHER", SMILE.repeat(1001)));
        cases.put("a control character", new ListingArchiveRequest(3L, "OTHER", "Ghi \u0007 chú"));
        Map<String, List<String>> expected = new LinkedHashMap<>();
        cases.keySet().forEach(name -> expected.put(name, name.contains("dataVersion") ? List.of("dataVersion")
                : name.contains("group") ? List.of("reasonGroup") : List.of("note")));

        Map<String, List<String>> found = new LinkedHashMap<>();
        cases.forEach((name, request) -> found.put(name, fields(request)));

        assertEquals(expected, found);
    }

    @Test
    void validate_validShapes_noEntry() {
        Map<String, ListingArchiveRequest> cases = new LinkedHashMap<>();
        cases.put("no note", new ListingArchiveRequest(3L, "UNIT_LET", null));
        cases.put("a blank note", new ListingArchiveRequest(3L, "CREATED_IN_ERROR", " \r\n\t "));
        cases.put("1,000 code points", new ListingArchiveRequest(0L, "ADVERTISING_ENDED", SMILE.repeat(1000)));
        cases.put("a note", new ListingArchiveRequest(3L, "OTHER", NOTE));
        Map<String, List<String>> expected = new LinkedHashMap<>();
        cases.keySet().forEach(name -> expected.put(name, List.of()));

        Map<String, List<String>> found = new LinkedHashMap<>();
        cases.forEach((name, request) -> found.put(name, fields(request)));

        assertEquals(expected, found);
    }

    @Test
    void toString_namesNoGroupOrNote() {
        String text = new ListingArchiveRequest(3L, "CREATED_IN_ERROR", "SECRET-NOTE").toString();

        assertEquals("ListingArchiveRequest[hidden]", text);
        assertFalse(text.contains("SECRET-NOTE") || text.contains("CREATED_IN_ERROR"), text);
    }

    /** The entries of the 400: each violation's property, once, sorted. */
    private static List<String> fields(Object request) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        return List.copyOf(violations.stream().map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toCollection(TreeSet::new)));
    }
}
