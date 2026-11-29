package vn.sunvibe.listing.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.command.ListingArchiveCommand;
import vn.sunvibe.listing.core.application.query.ListingArchiveView;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.presentation.dto.request.ListingArchiveRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingArchiveResponse;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The archive request into its command and the archive read into its answer (listing-publish E06-S9 spec sections 4.1,
 * 4.2; plan E06S9-P5): copied as they are, the codes by name; no text names the group or the note.
 */
class ListingArchiveConverterTest {

    private static final String LISTING = "01LISTING00000000000000001";
    private static final String NOTE = "Ghi chú riêng";
    private static final Instant AT = Instant.parse("2026-11-29T03:00:00.000001Z");

    private final ListingStopConverter converter = new ListingStopConverter();

    @Test
    void toArchiveCommand_fieldsCopied() {
        ListingArchiveCommand command = converter.toArchiveCommand(LISTING,
                new ListingArchiveRequest(5L, "UNIT_LET", NOTE));

        assertAll(
                () -> assertEquals(new ListingArchiveCommand(LISTING, 5L, "UNIT_LET", NOTE), command),
                () -> assertEquals(new ListingArchiveCommand(LISTING, 0L, "OTHER", null),
                        converter.toArchiveCommand(LISTING, new ListingArchiveRequest(0L, "OTHER", null))),
                () -> assertEquals("ListingArchiveCommand[" + LISTING + ", 5]", command.toString()));
    }

    @Test
    void toResponse_fiveAnswers_copied() {
        List<ListingArchiveView> views = List.of(
                new ListingArchiveView(LISTING, true, ArchiveReasonGroup.UNIT_LET, NOTE, AT, false, ListingState.PAUSED,
                        false),
                new ListingArchiveView(LISTING, true, ArchiveReasonGroup.AGREEMENT_ENDED, null, AT, true,
                        ListingState.URGENTLY_UNPUBLISHED, false),
                ListingArchiveView.archivedWithoutRecord(LISTING),
                new ListingArchiveView(LISTING, true, ArchiveReasonGroup.AGREEMENT_ENDED, null, null, true, null,
                        false),
                ListingArchiveView.unarchived(LISTING, true));

        List<ListingArchiveResponse> responses = views.stream().map(converter::toResponse).toList();

        assertAll(
                () -> assertEquals(List.of(
                        new ListingArchiveResponse(true, "UNIT_LET", NOTE, AT, false, "PAUSED", false),
                        new ListingArchiveResponse(true, "AGREEMENT_ENDED", null, AT, true, "URGENTLY_UNPUBLISHED",
                                false),
                        new ListingArchiveResponse(true, null, null, null, null, null, false),
                        new ListingArchiveResponse(true, "AGREEMENT_ENDED", null, null, true, null, false),
                        new ListingArchiveResponse(false, null, null, null, null, null, true)), responses),
                () -> assertFalse(responses.getFirst().toString().contains(NOTE), responses.getFirst().toString()));
    }
}
