package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.query.ListingSitemapEntryView;
import vn.sunvibe.listing.core.application.query.ListingSitemapView;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingSitemapQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.SitemapCandidate;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Use Case Implementation - the sitemap feed (listing-detail E07-S4 spec E07S4-D8; ADR-012 decisions 2, 4), read as
 * {@link ListingPublicQueryService} reads the public list: one read-only transaction at {@code REPEATABLE_READ}, one clock
 * reading, no lock, no log line. The candidates of the list's SQL prefilter are walked by code in chunks of the set
 * read's bound, each chunk's display facts in one set read and the same rule of a shown listing, until the 251st shown
 * one; any candidate read must be readable, else the answer fails. The 251st only says that the answer goes on: hidden
 * candidates never do, so a caller cannot tell that they exist.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ListingSitemapQueryService implements ListingSitemapQueryUseCase {

    /** E07S4-D8: shown listings an answer. */
    static final int MAX_ENTRIES = 250;

    private final ListingDomainRepository listings;
    private final DisplayConditionsAssembler assembler;
    private final WardCatalogPort wards;

    public ListingSitemapQueryService(ListingDomainRepository listings, DisplayConditionsAssembler assembler,
                                      WardCatalogPort wards) {
        this.listings = listings;
        this.assembler = assembler;
        this.wards = wards;
    }

    @Override
    public ListingSitemapView sitemapEntries(String afterOrNull) {
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        List<SitemapCandidate> shown = shownAfter(afterOrNull, now);
        if (shown.size() <= MAX_ENTRIES) {
            return new ListingSitemapView(entriesOf(shown), null);
        }
        List<SitemapCandidate> answered = shown.subList(0, MAX_ENTRIES);
        return new ListingSitemapView(entriesOf(answered), answered.getLast().code());
    }

    /**
     * The shown candidates after the code, at most {@code MAX_ENTRIES + 1}. The cursor between two chunks is the last
     * candidate read, hidden or not; it never leaves this method.
     */
    private List<SitemapCandidate> shownAfter(String afterOrNull, Instant now) {
        LocalDate bound = FreshnessPolicy.earliestHoldingConfirmedOn(now);
        List<SitemapCandidate> shown = new ArrayList<>();
        String cursor = afterOrNull;
        while (shown.size() <= MAX_ENTRIES) {
            List<SitemapCandidate> chunk = listings.findSitemapCandidates(bound, cursor,
                    DisplayConditionsAssembler.MAX_ROWS);
            Map<String, FreshnessSummary> freshness = new HashMap<>();
            chunk.forEach(candidate -> freshness.put(candidate.row().listingId(), candidate.freshness()));
            List<ListingConditions> facts = assembler.withoutLock(chunk.stream().map(SitemapCandidate::row).toList(),
                    freshness, now);
            if (!facts.stream().allMatch(ListingConditions::readable)) {
                throw new IllegalStateException("a listing's display facts could not be read");
            }
            for (int index = 0; index < chunk.size() && shown.size() <= MAX_ENTRIES; index++) {
                SitemapCandidate candidate = chunk.get(index);
                // listing-publish BR-11, listing BR-4: the rule of a shown listing over the published terms
                if (ListingDisplayPolicy.liveReasons(facts.get(index).conditionsOrNull(), candidate.publishedTerms(),
                        now).isEmpty()) {
                    shown.add(candidate);
                }
            }
            if (chunk.size() < DisplayConditionsAssembler.MAX_ROWS) {
                break;
            }
            cursor = chunk.getLast().code();
        }
        return shown;
    }

    /** The entries of the answered listings, the catalog asked once per distinct ward of them (E07S4-D8). */
    private List<ListingSitemapEntryView> entriesOf(List<SitemapCandidate> answered) {
        Map<String, WardFacts> wardsRead = new HashMap<>();
        List<ListingSitemapEntryView> entries = new ArrayList<>(answered.size());
        for (SitemapCandidate candidate : answered) {
            WardFacts ward = ListingPublicQueryService.wardOf(candidate.provinceCodeOrNull(),
                    candidate.wardCodeOrNull(), wards, wardsRead);
            ListingUrlWords words = ListingUrlWords.of(candidate.propertyTypeOrNull(), candidate.bedrooms(),
                    ward == null ? null : ward.wardType(), ward == null ? null : ward.wardName());
            entries.add(new ListingSitemapEntryView(candidate.code(), words.value(), candidate.lastChangedAt(),
                    candidate.provinceCodeOrNull(), candidate.wardCodeOrNull()));
        }
        return entries;
    }
}
