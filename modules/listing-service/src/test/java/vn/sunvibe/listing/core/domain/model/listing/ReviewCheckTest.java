package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The checklist an approval confirms (listing-publish BR-7; E06-S4 spec E06S4-D6, E06-S13 spec 4.7): version 1 holds the
 * five codes stored decisions were taken with, version 2 all seven, each in BR-7's order; an approval asks for version 2.
 */
class ReviewCheckTest {

    @Test
    void versionOne_fiveCodesInOrder() {
        assertEquals(2, ReviewCheck.CHECKLIST_VERSION);
        assertEquals(List.of("CONTENT_MATCHES_UNIT", "TEXT_FOLLOWS_RULES", "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS",
                "AGREEMENT_END_AND_RIGHT"), ReviewCheck.VERSION_1.stream().map(Enum::name).toList());
        assertEquals(List.of("CONTENT_MISMATCH", "PHOTO_NOT_ACCEPTED", "PHOTO_OUTSIDE_CONSENT", "TEXT_RULE_VIOLATION",
                "MISSING_INFORMATION", "TERMS_MISMATCH", "OTHER"),
                List.of(ChangeReason.values()).stream().map(Enum::name).toList());
        assertEquals(List.of("SUSPECTED_FRAUD", "WRONG_UNIT", "SERIOUS_VIOLATION", "OTHER"),
                List.of(RejectionGroup.values()).stream().map(Enum::name).toList());
        assertEquals(List.of("NOT_A_REVIEWER", "AUTHOR", "ASSIGNED_SALE", "NOT_PENDING", "LISTING_ARCHIVED"),
                List.of(ReviewIneligibility.values()).stream().map(Enum::name).toList());
    }

    /** S13-AC-11: version 1 keeps the codes it was stored with; version 2 holds BR-7's seven items in their order. */
    @Test
    void versions_oneAndTwo_theirCodesInOrder() {
        assertEquals(List.of("CONTENT_MATCHES_UNIT", "TEXT_FOLLOWS_RULES", "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS",
                "AGREEMENT_END_AND_RIGHT"), ReviewCheck.VERSION_1.stream().map(Enum::name).toList());
        assertEquals(List.of("CONTENT_MATCHES_UNIT", "PHOTOS_FOLLOW_RULES", "TEXT_FOLLOWS_RULES",
                "TERMS_MATCH_AGREEMENT", "NO_FRAUD_SIGNS", "AGREEMENT_END_AND_RIGHT", "EARLIER_LISTINGS_CHECKED"),
                ReviewCheck.VERSION_2.stream().map(Enum::name).toList());
    }
}
