package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingCursorException;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingListQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The internal listing list (listing-publish US-10 AC-1, AC-2, AC-5; E06-S16a spec E06S16a-D1 to D5, D10). Candidates
 * come from listing's own rows, newest id first, with the SQL conditions of the filters (D5), 251 at a time: the first
 * 250 are kept to the caller's scope (D1), evaluated as one set (D2) and filtered in Java; the read stops at the 51st
 * matching row, when the candidates end, or after four chunks, the window (D4). A caller who does not read every listing
 * is limited: their cursor is checked first, and the window gives them no position outside their rows. Only an answer
 * that fills the window writes a log line, of counts only.
 */
@Service
public class ListingListQueryService implements ListingListQueryUseCase {

    private static final Logger LOG = LoggerFactory.getLogger(ListingListQueryService.class);

    /** listing-publish E06S16a-D4: the rows of one answer. */
    static final int PAGE_SIZE = 50;
    /** listing-publish E06S16a-D4: the candidates evaluated a chunk, E05's bound of one set read. */
    static final int CHUNK_SIZE = AdvertisingRightPort.MAX_PAIRS;
    /** listing-publish E06S16a-D4: the chunks of one answer, the window of 1,000 candidates. */
    static final int MAX_CHUNKS = 4;

    private final ListingDomainRepository listings;
    private final ListingListItemAssembler items;

    public ListingListQueryService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                   DisplayConditionsAssembler assembler) {
        this.listings = listings;
        this.items = new ListingListItemAssembler(listings, rights, assembler);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingListView listings(ListingListQuery query, ListingViewer viewer) {
        return listingsAt(query, viewer, AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS));
    }

    /** The answer at {@code now}, read once for the whole answer. */
    ListingListView listingsAt(ListingListQuery query, ListingViewer viewer, Instant now) {
        long started = System.nanoTime();
        boolean limited = !ListingAccessPolicy.mayReadReviews(viewer.expandedAuthorities());
        if (limited && query.cursorOrNull() != null) {
            checkCursor(query.cursorOrNull(), viewer, now);
        }
        ListingListCriteria criteria = criteriaOf(query, now);
        Predicate<ListingListView.Item> matches = predicateOf(query);
        List<ListingListView.Item> rows = new ArrayList<>();
        String bound = query.cursorOrNull();
        for (int chunk = 0; chunk < MAX_CHUNKS; chunk++) {
            List<ListingListCandidate> candidates = listings.findListCandidates(criteria, bound, CHUNK_SIZE + 1);
            List<ListingListCandidate> evaluated = candidates.subList(0, Math.min(CHUNK_SIZE, candidates.size()));
            for (ListingListView.Item item : itemsOf(evaluated, viewer, now)) {
                if (matches.test(item)) {
                    rows.add(item);
                    // (a) a 51st row: the 50th row's id
                    if (rows.size() > PAGE_SIZE) {
                        return new ListingListView(rows.subList(0, PAGE_SIZE), true,
                                rows.get(PAGE_SIZE - 1).listingId());
                    }
                }
            }
            // (b) the candidates ended
            if (candidates.size() <= CHUNK_SIZE) {
                return new ListingListView(rows, false, null);
            }
            bound = evaluated.getLast().row().listingId();
        }
        // (c) the window is full: a limited caller is never given a position outside their rows
        String cursor = limited ? (rows.isEmpty() ? null : rows.getLast().listingId()) : bound;
        LOG.info("LISTING_LIST_WINDOW_FULL limited={} rows={} filters={} millis={}", limited, rows.size(),
                query.filterCount(), (System.nanoTime() - started) / 1_000_000);
        return new ListingListView(rows, true, cursor);
    }

    /**
     * The SQL conditions of D5's table: those that listing's own columns decide and that no row the filter's predicate
     * keeps fails. The stored state is the {@code state} filter's when one other than Archived is given, else Published
     * when {@code visible=true}.
     */
    static ListingListCriteria criteriaOf(ListingListQuery query, Instant now) {
        ListingState state = query.stateOrNull() == ListingState.ARCHIVED ? null : query.stateOrNull();
        boolean visible = Boolean.TRUE.equals(query.visibleOrNull());
        if (state == null && visible) {
            state = ListingState.PUBLISHED;
        }
        DisplayReason reason = query.reasonOrNull();
        boolean due = Boolean.TRUE.equals(query.reconfirmationDueOrNull());
        boolean notArchived = due || (reason != null && reason != DisplayReason.LISTING_STATE);
        return new ListingListCriteria(state, notArchived, visible, reason == DisplayReason.TERMS_NOT_IN_EFFECT,
                reason == DisplayReason.FRESHNESS ? FreshnessPolicy.earliestHoldingConfirmedOn(now) : null,
                due ? FreshnessPolicy.dueOnOrBefore(now) : null, query.takedownMarkedOrNull());
    }

    /** One predicate per filter set, built once (D5): every filter decides on the row's answer; they combine with AND. */
    private static Predicate<ListingListView.Item> predicateOf(ListingListQuery query) {
        List<Predicate<ListingListView.Item>> predicates = new ArrayList<>();
        if (query.stateOrNull() != null) {
            predicates.add(item -> item.state() == query.stateOrNull());
        }
        if (query.visibleOrNull() != null) {
            predicates.add(item -> item.visible() == query.visibleOrNull());
        }
        if (query.reasonOrNull() != null) {
            predicates.add(item -> item.reasons().contains(query.reasonOrNull()));
        }
        if (query.reconfirmationDueOrNull() != null) {
            predicates.add(item -> item.reconfirmationDue() == query.reconfirmationDueOrNull());
        }
        if (query.takedownMarkedOrNull() != null) {
            predicates.add(item -> item.takedownMarked() == query.takedownMarkedOrNull());
        }
        // both end-date bounds inclusive; a row without an end date matches no bound
        if (query.agreementEndFromOrNull() != null) {
            predicates.add(item -> item.agreementEndDateOrNull() != null
                    && !item.agreementEndDateOrNull().isBefore(query.agreementEndFromOrNull()));
        }
        if (query.agreementEndToOrNull() != null) {
            predicates.add(item -> item.agreementEndDateOrNull() != null
                    && !item.agreementEndDateOrNull().isAfter(query.agreementEndToOrNull()));
        }
        return item -> predicates.stream().allMatch(predicate -> predicate.test(item));
    }

    /**
     * D4: a limited caller's cursor names a listing they may read now, by its row and the standing of its agreement;
     * an unknown id, another Sale's listing and one whose standing E05 no longer returns are refused alike.
     */
    private void checkCursor(String cursor, ListingViewer viewer, Instant now) {
        ListingRow row = listings.findRow(cursor).orElseThrow(ListingCursorException::new);
        AgreementStandingFacts standing = items.standingsOf(List.of(row.agreementId()), now).get(row.agreementId());
        if (standing == null || !ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(),
                standing.basisLeadAssigneeIdOrNull())) {
            throw new ListingCursorException();
        }
    }

    /**
     * The rows of one chunk in the caller's scope, each with its answer, in the candidates' order (the list rule of
     * {@link ListingListItemAssembler}): no candidate costs no read; otherwise one set read of E05's standings for the
     * chunk's agreements, then the assembler.
     */
    private List<ListingListView.Item> itemsOf(List<ListingListCandidate> candidates, ListingViewer viewer,
                                               Instant now) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<String> agreementIds = new LinkedHashSet<>();
        candidates.forEach(candidate -> agreementIds.add(candidate.row().agreementId()));
        Map<String, AgreementStandingFacts> standings = items.standingsOf(List.copyOf(agreementIds), now);
        return items.itemsOf(candidates, standings, viewer, now);
    }
}
