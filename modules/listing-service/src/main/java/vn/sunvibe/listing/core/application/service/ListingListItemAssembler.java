package vn.sunvibe.listing.core.application.service;

import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingRow;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The list's row rule (listing-publish E06-S16a spec E06S16a-D1, D2), shared by the internal list and the code lookup
 * (listing-detail E07-S15b spec section 4.4, E07S15b-D4), so both answer the same state, verdict, reasons and groups.
 * A plain class each service builds from the collaborators it already has; not a bean.
 */
final class ListingListItemAssembler {

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final DisplayConditionsAssembler assembler;

    ListingListItemAssembler(ListingDomainRepository listings, AdvertisingRightPort rights,
                             DisplayConditionsAssembler assembler) {
        this.listings = listings;
        this.rights = rights;
        this.assembler = assembler;
    }

    /**
     * The rows of one chunk in the caller's scope, each with its answer, in the candidates' order. Out-of-scope rows are
     * dropped before the set read and the marked-ids read (D1); a row with no standing reads Archived (E06S1-D5), and
     * only a caller who reads every listing keeps it. None in scope: an empty answer and no further read.
     */
    List<ListingListView.Item> itemsOf(List<ListingListCandidate> candidates,
                                       Map<String, AgreementStandingFacts> standings, ListingViewer viewer,
                                       Instant now) {
        List<ListingListCandidate> inScope = new ArrayList<>();
        for (ListingListCandidate candidate : candidates) {
            AgreementStandingFacts standing = standings.get(candidate.row().agreementId());
            if (ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(),
                    standing == null ? null : standing.basisLeadAssigneeIdOrNull())) {
                inScope.add(candidate);
            }
        }
        if (inScope.isEmpty()) {
            return List.of();
        }
        List<ListingRow> rows = inScope.stream().map(ListingListCandidate::row).toList();
        Map<String, FreshnessSummary> freshness = new HashMap<>();
        inScope.forEach(candidate -> freshness.put(candidate.row().listingId(), candidate.freshness()));
        List<ListingConditions> entries = assembler.fromOneRead(rows, freshness, now);
        Set<String> marked = listings.findMarkedListingIds(rows.stream().map(ListingRow::listingId).toList());
        List<ListingListView.Item> items = new ArrayList<>(inScope.size());
        for (int index = 0; index < inScope.size(); index++) {
            ListingListCandidate candidate = inScope.get(index);
            AgreementStandingFacts standing = standings.get(candidate.row().agreementId());
            items.add(itemOf(candidate, entries.get(index), standing == null || standing.ended(),
                    marked.contains(candidate.row().listingId()), now));
        }
        return items;
    }

    /** One row's answer (D2). */
    private static ListingListView.Item itemOf(ListingListCandidate candidate, ListingConditions entry, boolean ended,
                                               boolean marked, Instant now) {
        ListingRow row = candidate.row();
        ListingState state = row.storedState().effective(ended);
        LocalDate endDate = entry.agreementEndDateOrNull();
        // (1) Archived, stored or by an agreement that ended: the state's reason only, nothing else evaluated
        if (state == ListingState.ARCHIVED) {
            return new ListingListView.Item(row.listingId(), row.code().value(), state, row.createdAt(), false, true,
                    List.of(DisplayReason.LISTING_STATE), List.of(), false, marked, endDate);
        }
        boolean due = FreshnessPolicy.reconfirmationDue(candidate.freshness(), now);
        // (2) a fact unreadable: the reason the state decides, none for Published
        if (!entry.readable()) {
            List<DisplayReason> reasons = state == ListingState.PUBLISHED ? List.of()
                    : List.of(DisplayReason.LISTING_STATE);
            return new ListingListView.Item(row.listingId(), row.code().value(), state, row.createdAt(), false, false,
                    reasons, List.of(), due, marked, endDate);
        }
        // (3) the live revision's reasons; without one there are no terms to compare
        DisplayConditions conditions = entry.conditionsOrNull();
        List<DisplayReason> reasons = ListingDisplayPolicy.liveReasons(conditions, candidate.liveTermsOrNull(), now);
        if (candidate.liveTermsOrNull() == null) {
            reasons = reasons.stream().filter(reason -> reason != DisplayReason.TERMS_NOT_IN_EFFECT).toList();
        }
        // (4) shown: Published with a publication row and no reason; (5) E05's groups only with its reason
        boolean visible = candidate.published() && reasons.isEmpty();
        List<AgreementReasonGroup> groups = reasons.contains(DisplayReason.ADVERTISING_RIGHT)
                ? conditions.agreementGroups() : List.of();
        return new ListingListView.Item(row.listingId(), row.code().value(), state, row.createdAt(), visible, true,
                reasons, groups, due, marked, endDate);
    }

    /** E05's standings by agreement; an agreement answered twice is a broken port and fails the read. */
    Map<String, AgreementStandingFacts> standingsOf(List<String> agreementIds, Instant now) {
        Map<String, AgreementStandingFacts> byAgreement = new HashMap<>();
        for (AgreementStandingFacts standing : rights.standings(agreementIds, now)) {
            if (byAgreement.putIfAbsent(standing.agreementId(), standing) != null) {
                throw new IllegalStateException("E05 answered one agreement's standing twice");
            }
        }
        return byAgreement;
    }
}
