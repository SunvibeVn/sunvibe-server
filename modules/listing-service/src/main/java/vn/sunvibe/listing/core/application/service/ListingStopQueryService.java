package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingArchiveView;
import vn.sunvibe.listing.core.application.query.ListingStopsView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingStopQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingReviewPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the controls read of a listing's stops (listing-publish US-8 AC-1 to AC-4, BR-12, BR-17;
 * E06-S8 spec E06S8-D2, D10, D12). One read-only {@code REPEATABLE_READ} transaction and no lock, so its statements
 * share one snapshot: the open records, the row, E05's standing (plain values: the assignee and whether the agreement
 * ended; a standing E05 no longer returns reads as ended with no assignee), the scope of the listing read, then, unless
 * archived, the working set and, for an urgently unpublished listing, the authors of the Live revision. It checks no
 * invariant: it answers what its snapshot holds. No user id is answered. The archive read (listing-publish E06-S9 spec
 * E06S9-D12) is another such snapshot: the row, E05's standing, the scope, then the stored archive record when the row
 * is stored archived.
 */
@Service
public class ListingStopQueryService implements ListingStopQueryUseCase {

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;

    public ListingStopQueryService(ListingDomainRepository listings, AdvertisingRightPort rights) {
        this.listings = listings;
        this.rights = rights;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingStopsView stops(String listingId, ListingViewer viewer) {
        Instant now = now();
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        OpenStops stops = listings.findOpenStops(listingId);
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        Optional<AgreementStandingFacts> standing = rights.standings(List.of(row.agreementId()), now).stream()
                .filter(found -> row.agreementId().equals(found.agreementId()))
                .findFirst();
        boolean ended = standing.map(AgreementStandingFacts::ended).orElse(true);
        String assignee = standing.map(AgreementStandingFacts::basisLeadAssigneeIdOrNull).orElse(null);
        Set<String> authorities = viewer.expandedAuthorities();
        // listing BR-5, BR-16: the scope of the listing read; outside it, the one "not found"
        if (!ListingAccessPolicy.mayReadListing(authorities, viewer.userId(), assignee)) {
            throw new ListingNotFoundException();
        }
        ListingState state = row.storedState().effective(ended);
        // listing-publish US-9 AC-3 (E06S6-D11's archived read): an archived listing shows no stop and permits nothing
        if (state == ListingState.ARCHIVED) {
            return new ListingStopsView(row.listingId(), state, row.rowVersion(), null, null, null, null, false, false,
                    false, false, List.of());
        }
        Listing listing = listings.findForPutLive(row.listingId(), null).orElseThrow(ListingNotFoundException::new);
        Optional<ListingRevision> live = revisionWith(listing, RevisionStatus.LIVE);
        Optional<ListingRevision> approved = revisionWith(listing, RevisionStatus.APPROVED);
        boolean mayPause = ListingAccessPolicy.mayPause(authorities, viewer.userId(), assignee);
        boolean mayTakeDown = ListingAccessPolicy.mayTakeDown(authorities, viewer.userId(), assignee);
        // E06S8-D12: the reasons only for an urgently unpublished listing, over the Live revision's authors
        List<ReviewIneligibility> reasons = state == ListingState.URGENTLY_UNPUBLISHED
                ? ListingReviewPolicy.reinstatementIneligibility(authorities, viewer.userId(), assignee,
                live.map(revision -> listings.findAuthors(Set.of(revision.id())).getOrDefault(revision.id(), Set.of()))
                        .orElse(Set.of()))
                : List.of();
        return new ListingStopsView(row.listingId(), state, row.rowVersion(), pauseOf(stops), takedownOf(stops),
                live.map(ListingRevision::revisionNo).orElse(null), approved.map(ListingRevision::revisionNo).orElse(null),
                state == ListingState.PUBLISHED && mayPause,
                state == ListingState.PAUSED && mayPause,
                (state == ListingState.UNPUBLISHED || state == ListingState.PUBLISHED || state == ListingState.PAUSED)
                        && mayTakeDown,
                state == ListingState.URGENTLY_UNPUBLISHED && reasons.isEmpty(),
                reasons);
    }

    /**
     * listing-publish E06-S9 spec E06S9-D12: the id's form, the row and E05's standing, the scope of the listing read,
     * then the first of the five answers that holds: (1) stored archived with its record; (2) stored archived without one;
     * (3) E05 answers the agreement ended; (4) E05 answers no standing; (5) not archived, with the viewer's hint.
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingArchiveView archive(String listingId, ListingViewer viewer) {
        Instant now = now();
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        Optional<AgreementStandingFacts> standing = rights.standings(List.of(row.agreementId()), now).stream()
                .filter(found -> row.agreementId().equals(found.agreementId()))
                .findFirst();
        String assignee = standing.map(AgreementStandingFacts::basisLeadAssigneeIdOrNull).orElse(null);
        Set<String> authorities = viewer.expandedAuthorities();
        // listing BR-5: the archive's private note is guarded by the scope of the listing read
        if (!ListingAccessPolicy.mayReadListing(authorities, viewer.userId(), assignee)) {
            throw new ListingNotFoundException();
        }
        if (row.storedState() == ListingState.ARCHIVED) {
            return listings.findArchive(listingId)
                    .map(record -> new ListingArchiveView(listingId, true, record.reasonGroup(),
                            record.noteOrNull() == null ? null : record.noteOrNull().text(), record.archivedAt(),
                            record.reasonGroup().bySystem(), record.stateBefore(), false))
                    .orElseGet(() -> ListingArchiveView.archivedWithoutRecord(listingId));
        }
        if (standing.isEmpty()) {
            // E06S1-D5, E06S8-D2: a standing E05 no longer returns reads as archived; nobody recorded why
            return ListingArchiveView.archivedWithoutRecord(listingId);
        }
        if (standing.get().ended()) {
            // ADR-012 decision 2: the effective archive before the stored one, the system's reason without a time
            return new ListingArchiveView(listingId, true, ArchiveReasonGroup.AGREEMENT_ENDED, null, null, true, null,
                    false);
        }
        return ListingArchiveView.unarchived(listingId,
                ListingAccessPolicy.mayArchive(authorities, viewer.userId(), assignee));
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    private static ListingStopsView.Pause pauseOf(OpenStops stops) {
        return stops.pauseOrNull() == null ? null : new ListingStopsView.Pause(stops.pauseOrNull().reasonGroup(),
                stops.pauseOrNull().note().text(), stops.pauseOrNull().pausedAt());
    }

    private static ListingStopsView.Takedown takedownOf(OpenStops stops) {
        return stops.takedownOrNull() == null ? null : new ListingStopsView.Takedown(
                stops.takedownOrNull().reasonGroup(), stops.takedownOrNull().note().text(),
                stops.takedownOrNull().takenDownAt(), stops.takedownOrNull().stateBefore());
    }

    private static Optional<ListingRevision> revisionWith(Listing listing, RevisionStatus status) {
        return listing.revisions().stream().filter(revision -> revision.status() == status).findFirst();
    }
}
