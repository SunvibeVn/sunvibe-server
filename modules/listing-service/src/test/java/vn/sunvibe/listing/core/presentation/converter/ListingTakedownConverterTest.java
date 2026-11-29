package vn.sunvibe.listing.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.query.EarlierListingsView;
import vn.sunvibe.listing.core.application.query.TakedownMarksView;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierArchiveResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierListingResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierListingsResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierTakedownResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTakedownMarkResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTakedownMarksResponse;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The takedown reads into their answers (listing-publish E06-S9 spec sections 4.3, 4.4): copied as they are, the codes
 * by name, a null as null; no answer's text names a note or a name (listing BR-2).
 */
class ListingTakedownConverterTest {

    private static final String NOTE = "Ghi chú riêng";
    private static final String NAME = "Nguyễn Văn A";
    private static final Instant AT = Instant.parse("2026-11-29T03:00:00.000001Z");

    private final ListingTakedownConverter converter = new ListingTakedownConverter();

    @Test
    void toMarksResponse_countDetailsCopied() {
        TakedownMarksView details = new TakedownMarksView(2, true, List.of(
                new TakedownMarksView.Mark("TD-2345-67BA", TakedownReasonGroup.COMPLAINT, NOTE, AT, NAME),
                new TakedownMarksView.Mark("TD-2345-67CA", TakedownReasonGroup.SUSPECTED_FRAUD, NOTE, AT.plusSeconds(1),
                        null)));

        ListingTakedownMarksResponse response = converter.toResponse(details);

        assertAll(
                () -> assertEquals(new ListingTakedownMarksResponse(2, true, List.of(
                        new ListingTakedownMarkResponse("TD-2345-67BA", "COMPLAINT", NOTE, AT, NAME),
                        new ListingTakedownMarkResponse("TD-2345-67CA", "SUSPECTED_FRAUD", NOTE, AT.plusSeconds(1),
                                null))), response),
                () -> assertEquals(new ListingTakedownMarksResponse(1, false, List.of()),
                        converter.toResponse(new TakedownMarksView(1, false, List.of()))),
                () -> assertFalse(hasNoteOrName(response.toString()), response.toString()),
                () -> assertFalse(hasNoteOrName(response.marks().getFirst().toString())));
    }

    @Test
    void toEarlierResponse_entriesCopied() {
        EarlierListingsView.Takedown takedown = new EarlierListingsView.Takedown(TakedownReasonGroup.COMPLAINT, NOTE, AT,
                NAME, true, false);
        EarlierListingsView view = new EarlierListingsView(List.of(
                new EarlierListingsView.Entry("TD-2345-67BA", null, ListingState.ARCHIVED,
                        new EarlierListingsView.Archive(ArchiveReasonGroup.UNIT_LET, AT), List.of(takedown), true),
                new EarlierListingsView.Entry("TD-2345-67CA", null, ListingState.ARCHIVED,
                        new EarlierListingsView.Archive(null, null), List.of(), false),
                new EarlierListingsView.Entry("TD-2345-67DA", null, ListingState.UNPUBLISHED, null, List.of(), false)),
                true,
                List.of(new EarlierListingsView.Entry("TD-2345-67EA", "P102", ListingState.URGENTLY_UNPUBLISHED, null,
                        List.of(new EarlierListingsView.Takedown(TakedownReasonGroup.SERIOUS_DATA_ERROR, NOTE, AT, null,
                                false, false)), false)),
                false);

        ListingEarlierListingsResponse response = converter.toResponse(view);

        ListingEarlierTakedownResponse takedownResponse = new ListingEarlierTakedownResponse("COMPLAINT", NOTE, AT, NAME,
                true, false);
        assertAll(
                () -> assertEquals(new ListingEarlierListingsResponse(List.of(
                        new ListingEarlierListingResponse("TD-2345-67BA", null, "ARCHIVED",
                                new ListingEarlierArchiveResponse("UNIT_LET", AT), List.of(takedownResponse), true),
                        new ListingEarlierListingResponse("TD-2345-67CA", null, "ARCHIVED",
                                new ListingEarlierArchiveResponse(null, null), List.of(), false),
                        new ListingEarlierListingResponse("TD-2345-67DA", null, "UNPUBLISHED", null, List.of(), false)),
                        true,
                        List.of(new ListingEarlierListingResponse("TD-2345-67EA", "P102", "URGENTLY_UNPUBLISHED", null,
                                List.of(new ListingEarlierTakedownResponse("SERIOUS_DATA_ERROR", NOTE, AT, null, false,
                                        false)), false)),
                        false), response),
                () -> assertFalse(hasNoteOrName(response.toString()), response.toString()),
                () -> assertFalse(hasNoteOrName(response.earlier().getFirst().toString())),
                () -> assertFalse(hasNoteOrName(takedownResponse.toString())));
    }

    private static boolean hasNoteOrName(String text) {
        return text.contains(NOTE) || text.contains(NAME);
    }
}
