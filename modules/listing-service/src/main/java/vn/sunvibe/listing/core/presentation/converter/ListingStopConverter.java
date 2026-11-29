package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingReinstateCommand;
import vn.sunvibe.listing.core.application.command.ListingResumeCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.query.ListingStateChangeResult;
import vn.sunvibe.listing.core.application.query.ListingStopsView;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPauseRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingReinstatementRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingResumptionRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingTakedownRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStateChangeResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStopsPauseResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStopsResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStopsTakedownResponse;

/**
 * The stop requests into their commands and the stop results into their answers (listing-publish E06-S8 spec section 4;
 * plan E06S8-P5): a pure function of its arguments. The codes and notes travel as the request carries them; the use
 * case reads them into the domain's values.
 */
@Component
public class ListingStopConverter {

    public ListingPauseCommand toPauseCommand(String listingId, ListingPauseRequest request) {
        return new ListingPauseCommand(listingId, request.dataVersion(), request.reasonGroup(), request.note());
    }

    public ListingResumeCommand toResumeCommand(String listingId, ListingResumptionRequest request) {
        return new ListingResumeCommand(listingId, request.dataVersion());
    }

    public ListingTakedownCommand toTakedownCommand(String listingId, ListingTakedownRequest request) {
        return new ListingTakedownCommand(listingId, request.dataVersion(), request.reasonGroup(), request.note());
    }

    public ListingReinstateCommand toReinstateCommand(String listingId, ListingReinstatementRequest request) {
        return new ListingReinstateCommand(listingId, request.dataVersion(), request.note());
    }

    public ListingStateChangeResponse toResponse(ListingStateChangeResult result) {
        return new ListingStateChangeResponse(result.listingId(), result.state().name(), result.dataVersion(),
                result.wentLiveRevisionNoOrNull());
    }

    public ListingStopsResponse toResponse(ListingStopsView view) {
        ListingStopsView.Pause pause = view.pauseOrNull();
        ListingStopsView.Takedown takedown = view.takedownOrNull();
        return new ListingStopsResponse(view.listingId(), view.state().name(), view.dataVersion(),
                pause == null ? null : new ListingStopsPauseResponse(pause.reasonGroup().name(), pause.note(),
                        pause.pausedAt()),
                takedown == null ? null : new ListingStopsTakedownResponse(takedown.reasonGroup().name(),
                        takedown.note(), takedown.takenDownAt(), takedown.stateBefore().name()),
                view.liveRevisionNoOrNull(), view.approvedRevisionNoOrNull(), view.viewerMayPause(),
                view.viewerMayResume(), view.viewerMayTakeDown(), view.viewerMayReinstate(),
                view.reinstateNotEligibleReasons().stream().map(Enum::name).toList());
    }
}
