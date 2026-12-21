package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The details a photo is recorded with (listing-publish US-3 AC-2, BR-2, BR-5; E06-S11 spec 4.2 check 14, 5.2). */
class ListingPhotoRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);

    @Test
    void violations_dateWindowEdges_todayAndSixtyDaysBeforeOnly() {
        assertEquals(List.of(), dated(TODAY));
        assertEquals(List.of(), dated(TODAY.minusDays(60)));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE)), dated(TODAY.plusDays(1)));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY)), dated(TODAY.minusDays(61)));
        assertEquals("capturedOn", dated(TODAY.plusDays(1)).getFirst().field());
        assertEquals("IN_FUTURE", dated(TODAY.plusDays(1)).getFirst().rule());
    }

    /** 17:00 UTC is midnight in Vietnam, so the next date is today there, and the window ends one day later. */
    @Test
    void violations_utcMidnight_vietnamDateDecides() {
        LocalDate before = FreshnessPolicy.today(Instant.parse("2026-12-20T16:59:59Z"));
        LocalDate after = FreshnessPolicy.today(Instant.parse("2026-12-20T17:00:00Z"));
        LocalDate taken = LocalDate.of(2026, 12, 21);

        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE)),
                ListingPhotoRules.violations(taken, true, null, before));
        assertEquals(List.of(), ListingPhotoRules.violations(taken, true, null, after));

        LocalDate oldest = LocalDate.of(2026, 10, 21);
        assertEquals(List.of(), ListingPhotoRules.violations(oldest, true, null, before));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY)),
                ListingPhotoRules.violations(oldest, true, null, after));
    }

    @ParameterizedTest
    @CsvSource({
            "PHONE_NUMBER, gọi 0905 123 456",
            "EMAIL, nhatro@gmail.com",
            "LINK, www.abc.vn",
            "SOCIAL_HANDLE, zalo",
            "FORBIDDEN_WORD, uy tín"})
    void violations_eachCaptionRule_captionEntry(RevisionRule rule, String caption) {
        assertEquals(List.of(PhotoViolation.caption(rule)),
                ListingPhotoRules.violations(TODAY, true, caption, TODAY));
        assertEquals("caption", PhotoViolation.caption(rule).field());
        assertEquals(rule.name(), PhotoViolation.caption(rule).rule());
    }

    @Test
    void violations_all_inCheckOrder() {
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY), PhotoViolation.photographer(),
                        PhotoViolation.caption(RevisionRule.PHONE_NUMBER), PhotoViolation.caption(RevisionRule.EMAIL),
                        PhotoViolation.caption(RevisionRule.LINK), PhotoViolation.caption(RevisionRule.SOCIAL_HANDLE),
                        PhotoViolation.caption(RevisionRule.FORBIDDEN_WORD)),
                ListingPhotoRules.violations(TODAY.minusDays(100), false,
                        "0905123456 nhatro@gmail.com www.abc.vn zalo uy tín", TODAY));
        assertEquals("photographerId", PhotoViolation.photographer().field());
        assertEquals("NOT_ACTIVE_STAFF", PhotoViolation.photographer().rule());
    }

    private static List<PhotoViolation> dated(LocalDate capturedOn) {
        return ListingPhotoRules.violations(capturedOn, true, "Phòng ngủ có cửa sổ", TODAY);
    }
}
