package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The shape of a decision at the edge (listing-publish US-4 AC-3, BR-7; E06-S4 spec E06S4-D6, RV-6): every broken shape
 * answers the entries of E06S4-D6's table, read as {@code ListingExceptionHandler.handleInvalidBody} reads them (the
 * field names Spring derives from the violations, each once); a list above its bound (seven checks or reasons, twenty
 * photos: E06-S13 spec 4.6) answers its own entry and nothing else; the note never reaches the request's text. Pinned
 * before listing-publish E06-S9 (spec section 8.1), which keeps these tests as they are but for the edits its section 8.3
 * lists.
 */
class ListingRevisionDecisionRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final List<String> SEVEN_CHECKS = List.of("CONTENT_MATCHES_UNIT", "PHOTOS_FOLLOW_RULES",
            "TEXT_FOLLOWS_RULES", "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS", "AGREEMENT_END_AND_RIGHT",
            "EARLIER_LISTINGS_CHECKED");
    private static final String NOTE = "Mô tả thiếu diện tích phòng.";
    private static final String MATCH = "decisionMatchesOutcome";
    private static final String PHOTOS = "notAcceptedPhotoIds";
    private static final String PHOTO = "0PHOTO" + "0".repeat(19) + "A";
    private static final String OTHER_PHOTO = "0PHOTO" + "0".repeat(19) + "B";

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    static Stream<Arguments> brokenShapes() {
        return Stream.of(
                Arguments.of("dataVersion missing", new ListingRevisionDecisionRequest(null, "APPROVED", SEVEN_CHECKS,
                        null, null, null, null, null), List.of("dataVersion")),
                Arguments.of("dataVersion negative", new ListingRevisionDecisionRequest(-1L, "APPROVED", SEVEN_CHECKS,
                        null, null, null, null, null), List.of("dataVersion")),
                Arguments.of("outcome missing", new ListingRevisionDecisionRequest(3L, null, SEVEN_CHECKS, null, null,
                        null, null, null), List.of("outcome")),
                Arguments.of("outcome PUBLISHED", new ListingRevisionDecisionRequest(3L, "PUBLISHED", SEVEN_CHECKS, null,
                        null, null, null, null), List.of("outcome")),
                Arguments.of("approved four checks", approved(SEVEN_CHECKS.subList(0, 4)), List.of(MATCH)),
                Arguments.of("approved a check twice", approved(List.of("CONTENT_MATCHES_UNIT", "PHOTOS_FOLLOW_RULES",
                        "TEXT_FOLLOWS_RULES", "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS", "AGREEMENT_END_AND_RIGHT",
                        "NO_FRAUD_SIGNS")), List.of(MATCH)),
                Arguments.of("approved with a note", new ListingRevisionDecisionRequest(3L, "APPROVED", SEVEN_CHECKS,
                        null, null, NOTE, null, null), List.of(MATCH)),
                Arguments.of("approved with reasons", new ListingRevisionDecisionRequest(3L, "APPROVED", SEVEN_CHECKS,
                        List.of("OTHER"), null, null, null, null), List.of(MATCH)),
                Arguments.of("approved an unknown third check", approved(List.of("CONTENT_MATCHES_UNIT",
                        "PHOTOS_FOLLOW_RULES", "PHOTOS_OK", "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS",
                        "AGREEMENT_END_AND_RIGHT", "EARLIER_LISTINGS_CHECKED")), List.of("checks[2]")),
                Arguments.of("returned without reasons", returned(null, NOTE), List.of(MATCH)),
                Arguments.of("returned with no reason", returned(List.of(), NOTE), List.of(MATCH)),
                Arguments.of("returned a reason twice", returned(List.of("OTHER", "OTHER"), NOTE), List.of(MATCH)),
                Arguments.of("returned without a note", returned(List.of("OTHER"), null), List.of(MATCH)),
                Arguments.of("returned a blank note", returned(List.of("OTHER"), " \r\n "), List.of(MATCH)),
                Arguments.of("returned a photo reason", returned(List.of("PHOTO_NOT_ACCEPTED"), NOTE), List.of(MATCH)),
                Arguments.of("rejected without a group", rejected(null, null, NOTE), List.of(MATCH)),
                Arguments.of("rejected with checks", rejected("WRONG_UNIT", SEVEN_CHECKS, NOTE), List.of(MATCH)),
                Arguments.of("rejected SPAM", rejected("SPAM", null, NOTE), List.of("rejectionGroup")),
                Arguments.of("note of 1,001 code points", returned(List.of("OTHER"), "a".repeat(1_001)),
                        List.of("note")),
                Arguments.of("note of 4,001 UTF-16 units", returned(List.of("OTHER"), "a".repeat(4_001)),
                        List.of("note")),
                Arguments.of("note with U+0007", returned(List.of("OTHER"), "Thiếu\u0007ảnh"), List.of("note")),
                Arguments.of("approved eight checks", approved(Stream.concat(SEVEN_CHECKS.stream(),
                        Stream.of("NO_FRAUD_SIGNS")).toList()), List.of("checks")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenShapes")
    void validate_brokenShape_entriesAsTable(String name, ListingRevisionDecisionRequest request,
                                             List<String> entries) {
        assertEquals(entries, entries(request), name);
    }

    @Test
    void validate_listsAboveSeven_onlyBoundEntries() {
        List<String> eightUnknown = List.of("A", "B", "C", "D", "E", "F", "G", "H");
        List<String> eightReasons = List.of("CONTENT_MISMATCH", "PHOTO_NOT_ACCEPTED", "PHOTO_OUTSIDE_CONSENT",
                "TEXT_RULE_VIOLATION", "MISSING_INFORMATION", "TERMS_MISMATCH", "OTHER", "OTHER");

        assertEquals(List.of("checks"), entries(new ListingRevisionDecisionRequest(null, "APPROVED", eightUnknown, null,
                null, null, null, null)));
        assertEquals(List.of("changeReasons"), entries(new ListingRevisionDecisionRequest(3L, "NEEDS_CHANGES", null,
                eightReasons, null, NOTE, null, null)));
        // both lists above seven, every other rule broken too: the two bound entries and nothing else
        assertEquals(Set.of("checks", "changeReasons"), Set.copyOf(entries(new ListingRevisionDecisionRequest(null,
                "PUBLISHED", eightUnknown, eightReasons, "SPAM", "\u0007", null, null))));
        assertEquals(2, entries(new ListingRevisionDecisionRequest(null, "PUBLISHED", eightUnknown, eightReasons, "SPAM",
                "\u0007", null, null)).size());
    }

    @Test
    void validate_validShapes_noViolation() {
        assertEquals(List.of(), entries(approved(SEVEN_CHECKS)));
        assertEquals(List.of(), entries(approved(SEVEN_CHECKS.reversed())));
        assertEquals(List.of(), entries(new ListingRevisionDecisionRequest(0L, "APPROVED", SEVEN_CHECKS, List.of(),
                null, "  ", null, null)));
        assertEquals(List.of(), entries(returned(List.of("TERMS_MISMATCH", "CONTENT_MISMATCH", "TEXT_RULE_VIOLATION",
                "MISSING_INFORMATION", "OTHER"), NOTE)));
        assertEquals(List.of(), entries(returnedNaming(List.of("TERMS_MISMATCH", "CONTENT_MISMATCH", "PHOTO_NOT_ACCEPTED",
                "TEXT_RULE_VIOLATION", "PHOTO_OUTSIDE_CONSENT", "MISSING_INFORMATION", "OTHER"), List.of(PHOTO))));
        assertEquals(List.of(), entries(returned(List.of("PHOTO_OUTSIDE_CONSENT"), NOTE)));
        assertEquals(List.of(), entries(returned(List.of("OTHER"), "a".repeat(1_000))));
        assertEquals(List.of(), entries(rejected("SUSPECTED_FRAUD", null, "Dòng một\r\nDòng hai")));
        assertEquals(List.of(), entries(rejected("OTHER", List.of(), NOTE)));
    }

    /** E06-S13 spec 4.6: the photos are named exactly with the reason "photo not accepted" of a return. */
    @Test
    void validate_photoListAndReason_eachMismatchRefused() {
        List<String> named = List.of(PHOTO);

        assertEquals(List.of(MATCH), entries(returnedNaming(List.of("PHOTO_NOT_ACCEPTED"), null)), "missing");
        assertEquals(List.of(MATCH), entries(returnedNaming(List.of("OTHER"), named)), "without the reason");
        assertEquals(List.of(MATCH), entries(returnedNaming(List.of("PHOTO_OUTSIDE_CONSENT"), named)),
                "a photo outside the consent is not named");
        assertEquals(List.of(MATCH), entries(new ListingRevisionDecisionRequest(3L, "APPROVED", SEVEN_CHECKS, null, null,
                null, null, named)), "with an approval");
        assertEquals(List.of(MATCH), entries(new ListingRevisionDecisionRequest(3L, "REJECTED", null, null, "WRONG_UNIT",
                NOTE, null, named)), "with a rejection");
    }

    /** E06-S13 spec 4.6: 1 to 20 distinct ids; each breach is the list's own entry, a list above 20 the only one. */
    @Test
    void validate_photoList_badIdRepeatedOrTwentyOne_itsField() {
        List<String> reason = List.of("PHOTO_NOT_ACCEPTED");
        List<String> twentyOne = IntStream.range(0, 21).mapToObj(i -> String.format("0PHOTO%020d", i)).toList();

        assertEquals(List.of(PHOTOS), entries(returnedNaming(reason, List.of(PHOTO, "not-an-id"))), "a bad id");
        assertEquals(List.of(PHOTOS), entries(returnedNaming(reason, Arrays.asList(PHOTO, null))), "null");
        assertEquals(List.of(PHOTOS), entries(returnedNaming(reason, List.of(PHOTO, OTHER_PHOTO, PHOTO))), "repeated");
        assertEquals(List.of(PHOTOS), entries(new ListingRevisionDecisionRequest(null, "NEEDS_CHANGES", null, reason, null,
                null, null, twentyOne)), "twenty-one");
        assertEquals(List.of(), entries(returnedNaming(reason, twentyOne.subList(0, 20))), "twenty");
        assertEquals(List.of(), entries(returnedNaming(reason, List.of(OTHER_PHOTO, PHOTO))), "in any order");
    }

    /** Plan E06S13-P8: an empty list is no list, as an empty list of reasons or checks is none. */
    @Test
    void validate_emptyPhotoList_countsAsNone() {
        assertEquals(List.of(), entries(returnedNaming(List.of("OTHER"), List.of())), "without the reason");
        assertEquals(List.of(), entries(new ListingRevisionDecisionRequest(3L, "APPROVED", SEVEN_CHECKS, null, null, null,
                null, List.of())), "with an approval");
        assertEquals(List.of(MATCH), entries(returnedNaming(List.of("PHOTO_NOT_ACCEPTED"), List.of())), "with it");
    }

    @Test
    void toString_namesNoNote() {
        ListingRevisionDecisionRequest request = rejected("WRONG_UNIT", null, "SECRET-NOTE");

        assertEquals("ListingRevisionDecisionRequest[hidden]", request.toString());
        assertFalse(request.toString().contains("SECRET-NOTE"));
    }

    private static ListingRevisionDecisionRequest approved(List<String> checks) {
        return new ListingRevisionDecisionRequest(3L, "APPROVED", checks, null, null, null, null, null);
    }

    private static ListingRevisionDecisionRequest returned(List<String> reasons, String note) {
        return new ListingRevisionDecisionRequest(3L, "NEEDS_CHANGES", null, reasons, null, note, null, null);
    }

    private static ListingRevisionDecisionRequest returnedNaming(List<String> reasons, List<String> photoIds) {
        return new ListingRevisionDecisionRequest(3L, "NEEDS_CHANGES", null, reasons, null, NOTE, null, photoIds);
    }

    private static ListingRevisionDecisionRequest rejected(String group, List<String> checks, String note) {
        return new ListingRevisionDecisionRequest(3L, "REJECTED", checks, null, group, note, null, null);
    }

    /**
     * listing-publish E06-S9 spec E06S9-D11: the handling note's bounds give its own entry; with a return or a rejection
     * it breaks the outcome's fields; with an approval it is admitted; blank is none.
     */
    @Test
    void validate_handlingNote_boundsAndOutcome() {
        String smile = new String(Character.toChars(0x1F600));
        assertEquals(List.of("handlingNote"), entries(approvedHandling("a".repeat(4_001))), "4,001 units");
        assertEquals(List.of("handlingNote"), entries(approvedHandling(smile.repeat(1_001))), "1,001 code points");
        assertEquals(List.of("handlingNote"), entries(approvedHandling("Đã\u0007xác minh")), "a control character");
        assertEquals(List.of(MATCH), entries(new ListingRevisionDecisionRequest(3L, "NEEDS_CHANGES", null,
                List.of("OTHER"), null, NOTE, "Đã xác minh", null)), "with a return");
        assertEquals(List.of(MATCH), entries(new ListingRevisionDecisionRequest(3L, "REJECTED", null, null,
                "WRONG_UNIT", NOTE, "Đã xác minh", null)), "with a rejection");
        assertEquals(List.of(), entries(approvedHandling("Đã xác minh")), "with an approval");
        assertEquals(List.of(), entries(approvedHandling(smile.repeat(1_000))), "1,000 code points");
        assertEquals(List.of(), entries(new ListingRevisionDecisionRequest(3L, "NEEDS_CHANGES", null,
                List.of("OTHER"), null, NOTE, " \r\n ", null)), "a blank one with a return is none");
    }

    private static ListingRevisionDecisionRequest approvedHandling(String handlingNote) {
        return new ListingRevisionDecisionRequest(3L, "APPROVED", SEVEN_CHECKS, null, null, null, handlingNote, null);
    }

    /**
     * The entries of the 400: each violation's field as Spring's validator adapter names it (a property, then
     * {@code [i]} for an element of a list), each once; sorted, since Bean Validation reports in no fixed order.
     */
    private static List<String> entries(ListingRevisionDecisionRequest request) {
        Set<String> fields = new LinkedHashSet<>();
        for (ConstraintViolation<ListingRevisionDecisionRequest> violation : VALIDATOR.validate(request)) {
            fields.add(fieldOf(violation.getPropertyPath()));
        }
        List<String> sorted = new ArrayList<>(fields);
        sorted.sort(null);
        return sorted;
    }

    private static String fieldOf(Path path) {
        StringBuilder field = new StringBuilder();
        boolean first = true;
        for (Path.Node node : path) {
            if (node.isInIterable() && !first) {
                field.append('[').append(node.getIndex() == null ? node.getKey() : node.getIndex()).append(']');
            }
            String name = node.getName();
            if (name != null && node.getKind() == ElementKind.PROPERTY && !name.startsWith("<")) {
                if (!first) {
                    field.append('.');
                }
                first = false;
                field.append(name);
            }
        }
        return field.toString();
    }
}
