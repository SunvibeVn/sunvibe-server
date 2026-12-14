package vn.sunvibe.listing.core.presentation.dto.request;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The bean rules of the report request at the edge (listing-detail E07-S2 spec 4.1, 5.4): each broken rule gives exactly
 * one violation, on the path {@code ListingExceptionHandler.handleInvalidBody} names as the entry's field. The domain
 * checks (the contact's form, the consent's version, OTHER's description) are not bean rules and are tested with the
 * content. The text of a request names no value.
 */
class ListingReportRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final String CODE = "TD-2222-2222";
    private static final String VERSION = "listing-report-2026-11-14";
    private static final ListingReportConsentInput CONSENT = new ListingReportConsentInput(true, VERSION);

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void validate_validRequest_noViolation() {
        List<ListingReportRequest> requests = List.of(
                new ListingReportRequest(CODE, ListingReportCategory.SUSPECTED_SCAM, "Chủ nhà đòi chuyển cọc trước.",
                        "0905 123 456", CONSENT),
                new ListingReportRequest(CODE, ListingReportCategory.ALREADY_RENTED, null, null, null),
                new ListingReportRequest("x".repeat(32), ListingReportCategory.OTHER, "a".repeat(1000), "b".repeat(254),
                        new ListingReportConsentInput(true, "v".repeat(40))));

        for (ListingReportRequest request : requests) {
            assertEquals(List.of(), paths(request), request.category().name());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenRules")
    void validate_eachBeanRule_itsFieldPath(String rule, ListingReportRequest request, String field) {
        assertEquals(List.of(field), paths(request));
    }

    @Test
    void toString_namesNoValue() {
        String text = new ListingReportRequest("SECRET-CODE", ListingReportCategory.OTHER, "SECRET-DESCRIPTION",
                "SECRET-CONTACT", new ListingReportConsentInput(true, "SECRET-VERSION")).toString();

        assertEquals("ListingReportRequest[hidden]", text);
        assertFalse(text.contains("SECRET"), text);
        assertEquals("ListingReportConsentInput[hidden]", new ListingReportConsentInput(true, "SECRET").toString());
    }

    static Stream<Arguments> brokenRules() {
        ListingReportCategory scam = ListingReportCategory.SUSPECTED_SCAM;
        return Stream.of(
                Arguments.of("a blank code", new ListingReportRequest("", scam, null, null, null), "listingCode"),
                Arguments.of("a code of 33", new ListingReportRequest("x".repeat(33), scam, null, null, null),
                        "listingCode"),
                Arguments.of("no category", new ListingReportRequest(CODE, null, null, null, null), "category"),
                Arguments.of("a description of 1,001",
                        new ListingReportRequest(CODE, scam, "a".repeat(1001), null, null), "description"),
                Arguments.of("a contact of 255", new ListingReportRequest(CODE, scam, null, "b".repeat(255), null),
                        "contact"),
                Arguments.of("accepted missing", new ListingReportRequest(CODE, scam, null, "0905123456",
                        new ListingReportConsentInput(null, VERSION)), "consent.accepted"),
                Arguments.of("accepted false", new ListingReportRequest(CODE, scam, null, "0905123456",
                        new ListingReportConsentInput(false, VERSION)), "consent.accepted"),
                Arguments.of("a blank version", new ListingReportRequest(CODE, scam, null, "0905123456",
                        new ListingReportConsentInput(true, "")), "consent.noticeVersion"),
                Arguments.of("a version of 41", new ListingReportRequest(CODE, scam, null, "0905123456",
                        new ListingReportConsentInput(true, "v".repeat(41))), "consent.noticeVersion"));
    }

    /** Every violation's property path, duplicates kept, so two rules broken on one field count twice. */
    private static List<String> paths(ListingReportRequest request) {
        return VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .sorted()
                .toList();
    }
}
