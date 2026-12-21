package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SHA256;

/**
 * Why a file may not become a photo of a listing (ADR-013 decision 1; listing-publish BR-5; E06-S12 spec 3.5, 5.7): the
 * two reasons in their order, and what is asked of the other modules for each.
 */
class ListingPhotoDuplicatesTest {

    private static final String OWN = "01OWNUNIT";
    private static final String PROPERTY = "01PROPERTY";
    private static final String OTHER_PROPERTY = "01OTHERPROPERTY";

    private final List<String> surveyAsked = new ArrayList<>();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private boolean surveyPhoto;
    private List<String> holders = List.of();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository() {
        @Override
        public List<String> findUnitsHoldingContent(String contentSha256, String exceptUnitId) {
            super.findUnitsHoldingContent(contentSha256, exceptUnitId);
            assertEquals(SHA256, contentSha256);
            assertEquals(OWN, exceptUnitId);
            return holders;
        }
    };
    private final ListingPhotoDuplicates duplicates = new ListingPhotoDuplicates(photos, sha256 -> {
        surveyAsked.add(sha256);
        return surveyPhoto;
    }, units);

    @Test
    void reason_surveyPhoto_surveyFirstAndNothingElseAsked() {
        surveyPhoto = true;
        holders = List.of("01HOLDER");

        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_SURVEY), duplicates.reasonAgainst(OWN, SHA256));

        assertEquals(List.of(SHA256), surveyAsked);
        assertEquals(List.of(), photos.contentCalls());
        assertEquals(List.of(), units.calls());
    }

    @Test
    void reason_noOtherUnit_noneAndPropertyNotAsked() {
        assertEquals(Optional.empty(), duplicates.reasonAgainst(OWN, SHA256));

        assertEquals(List.of(SHA256), surveyAsked);
        assertEquals(List.of("findUnitsHoldingContent"), photos.contentCalls());
        assertEquals(List.of(), units.calls());
    }

    @Test
    void reason_otherUnitOfSameProperty_none() {
        placed(OWN, PROPERTY);
        placed("01HOLDER", PROPERTY);
        holders = List.of("01HOLDER");

        assertEquals(Optional.empty(), duplicates.reasonAgainst(OWN, SHA256));
    }

    @Test
    void reason_unitOfOtherProperty_otherProperty() {
        placed(OWN, PROPERTY);
        placed("01HOLDER", PROPERTY);
        placed("01FAR", OTHER_PROPERTY);
        holders = List.of("01HOLDER", "01FAR");

        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));
    }

    /** The refusing side: nothing says the two share a property. */
    @Test
    void reason_unknownOtherUnit_otherProperty() {
        placed(OWN, PROPERTY);
        placed("01HOLDER", PROPERTY);
        holders = List.of("01HOLDER", "01UNKNOWN");

        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));
    }

    /** With no property of its own to compare, every other unit counts as one of another property. */
    @Test
    void reason_unknownOwnUnit_otherProperty() {
        placed("01HOLDER", PROPERTY);
        holders = List.of("01HOLDER");
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));

        holders = List.of("01UNKNOWN");
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));
    }

    /** property takes at most 250 units a call; the own unit is one of the first call's. */
    @Test
    void reason_manyUnits_callsOfAtMostTwoHundredFifty() {
        placed(OWN, PROPERTY);
        List<String> many = IntStream.range(0, 750).mapToObj(number -> "01HOLDER" + number).toList();
        many.forEach(unitId -> placed(unitId, PROPERTY));

        holders = many.subList(0, 249);
        assertEquals(Optional.empty(), duplicates.reasonAgainst(OWN, SHA256));
        assertEquals(List.of(call(withOwn(many.subList(0, 249)))), units.calls());

        holders = many.subList(0, 250);
        assertEquals(Optional.empty(), duplicates.reasonAgainst(OWN, SHA256));
        assertEquals(List.of(call(withOwn(many.subList(0, 249))), call(many.subList(249, 250))), callsSince(1));

        // the first of the second call is of another property: the third is never made
        placed(many.get(249), OTHER_PROPERTY);
        holders = many;
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));
        assertEquals(List.of(call(withOwn(many.subList(0, 249))), call(many.subList(249, 499))), callsSince(3));

        placed(many.get(0), OTHER_PROPERTY);
        assertEquals(Optional.of(Reason.PHOTO_SAME_AS_OTHER_PROPERTY), duplicates.reasonAgainst(OWN, SHA256));
        assertEquals(List.of(call(withOwn(many.subList(0, 249)))), callsSince(5));
    }

    private void placed(String unitId, String propertyId) {
        units.placement(new UnitPlacementFacts(unitId, null, propertyId));
    }

    private List<String> callsSince(int earlier) {
        return units.calls().subList(earlier, units.calls().size());
    }

    private static List<String> withOwn(List<String> others) {
        return Stream.concat(Stream.of(OWN), others.stream()).toList();
    }

    private static String call(List<String> unitIds) {
        return "placements " + unitIds;
    }
}
