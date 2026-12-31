package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPublicCardView;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;
import vn.sunvibe.listing.core.domain.model.listing.Pets;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.PublicListCandidate;
import vn.sunvibe.listing.core.domain.repository.PublicListCriteria;
import vn.sunvibe.listing.core.domain.repository.PublicListCursor;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Use Case Implementation - the anonymous answer about a listing (listing-publish E06-S7 spec E06S7-D5; listing BR-4,
 * BR-5, BR-6; listing-publish BR-11, BR-14; ADR-012 decisions 2, 4). One read-only transaction at {@code REPEATABLE_READ},
 * so the publication row, the listing row, the freshness summary and the answers of E05, property and survey, whose
 * reads join it (ADR-009), come from one snapshot; one clock reading; no lock (ADR-012 decision 2: the public reads
 * never lock).
 * Every hidden case is the one "not found"; a fact listing cannot read is not caught, so the answer fails closed
 * (E06S1-D9). No log line: nothing of the request, its code included, is written.
 * <p>
 * The public list (listing-search E07-S13 spec E07S13-D7 to D10) is read the same way, in one such transaction with one
 * clock reading: the candidates of an SQL prefilter by keyset, each chunk's display facts in one set read and the same
 * rule of a shown listing; any entry listing cannot read fails the whole list (E07S13-D9). No log line either.
 */
@Service
@Transactional(readOnly = true)
public class ListingPublicQueryService implements ListingPublicQueryUseCase {

    /** E07S13-D7: cards a page. */
    static final int PAGE_SIZE = 20;
    /** E07S13-D5: the last page. */
    static final int MAX_PAGE = 50;
    /** E07S13-D7: the count stops here, and so does the walk, at the next shown listing. */
    static final int MAX_COUNTED = 1_000;

    private final ListingDomainRepository listings;
    private final DisplayConditionsAssembler assembler;
    private final WardCatalogPort wards;
    private final VisitDateAssembler visitDates;
    private final ShownPhotosAssembler shownPhotos;

    public ListingPublicQueryService(ListingDomainRepository listings, DisplayConditionsAssembler assembler,
                                     WardCatalogPort wards, VisitDateAssembler visitDates,
                                     ShownPhotosAssembler shownPhotos) {
        this.listings = listings;
        this.assembler = assembler;
        this.wards = wards;
        this.visitDates = visitDates;
        this.shownPhotos = shownPhotos;
    }

    /**
     * The steps of E06S7-D5, the first that fails answering the one "not found": (1) the publication row of the code;
     * (2) the listing's row, stored Published (a row whose listing a later command left in another state never shows);
     * (3) E06-S6's display facts read without a lock and the rule of a shown revision over the row's terms, no reason.
     * The confirmation date is the freshness summary's, present because condition (e) held. Only then the KT-1 date of
     * the unit's usable sources, read once through {@link VisitDateAssembler} (listing-detail E07-S3 spec E07S3-D8, D9;
     * null when none holds, and a failure fails the read), and the photos shown under the permission of the same answer of
     * E05 (listing-publish E06-S14 spec 5.6). Then (4) for a ward code,
     * the catalog's ward and province names and ward kind through {@code WardCatalogPort} (listing-detail E07-S1 spec
     * E07S1-D2): a ward it does not hold, or holds in another province, fails closed; the URL words are built from the
     * type, the bedrooms and that ward (E07S1-D3).
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingPublicView publicListing(String code) {
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        ListingPublication publication = listings.findPublication(code).orElseThrow(ListingNotFoundException::new);
        ListingRow row = listings.findRow(publication.listingId()).orElseThrow(ListingNotFoundException::new);
        if (row.storedState() != ListingState.PUBLISHED) {
            throw new ListingNotFoundException();
        }
        ListingConditions entry = assembler.withoutLockAndSources(row, ListingState.PUBLISHED, now);
        DisplayConditions conditions = entry.conditionsOrNull();
        if (!ListingDisplayPolicy.liveReasons(conditions, publication.terms(), now).isEmpty()) {
            throw new ListingNotFoundException();
        }
        LocalDate lastConfirmedOn = conditions.freshness().confirmedOnOrNull();
        if (lastConfirmedOn == null) {
            throw new IllegalStateException("a shown listing has a valid confirmation");
        }
        // listing-detail E07-S3 spec E07S3-D8: survey is read once, only for a shown listing; a failure fails the read
        LocalDate surveyVisitedOnOrNull = visitDates.visitedOnOrNull(entry);
        ShownPhotosAssembler.Shown photos = shownPhotos.shownPhotos(row.listingId(), entry.photos());
        WardFacts ward = wardOf(publication.provinceCodeOrNull(), publication.wardCodeOrNull(), wards,
                new HashMap<>());
        String provinceNameOrNull = ward == null ? null : ward.provinceName();
        String wardNameOrNull = ward == null ? null : ward.wardName();
        String wardTypeOrNull = ward == null ? null : ward.wardType();
        ListingUrlWords words = ListingUrlWords.of(publication.propertyTypeOrNull(), publication.bedrooms(),
                wardTypeOrNull, wardNameOrNull);
        return new ListingPublicView(publication.code(), publication.transactionType(),
                publication.propertyTypeOrNull(), publication.provinceCodeOrNull(), publication.wardCodeOrNull(),
                words.value(), provinceNameOrNull, wardNameOrNull, wardTypeOrNull,
                publication.bedrooms(), publication.bathrooms(), publication.areaSqm(), publication.terms(),
                publication.title(), publication.description(), publication.features(),
                FreshnessPolicy.today(publication.wentLiveAt()), lastConfirmedOn, surveyVisitedOnOrNull, photos.photos(),
                photos.takenOnOrNull());
    }

    /**
     * The public list (listing-search E07-S13 spec E07S13-D7 to D10; E07-S8 spec 5.2, E07S8-D8, D9; E07-S9 spec 5.1,
     * E07S9-D1). The candidates of the SQL prefilter, confirmed on or after the earliest date that can still hold and
     * published in the query's province and wards and between its rents, each when set, are read in chunks of the set
     * read's bound, in the query's order; each chunk's display facts are read in one set read without a lock, and every
     * entry must be readable, else the whole read fails (E07S13-D9). The shown ones are kept in order, by the rule of a
     * shown listing over the published terms, until the 1,001st; a short chunk ends the walk. The page's slice of at most
     * 20 is then read as publications by their codes, each of which must come back, and its wards once per ward code
     * through the checks of the one-listing read.
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingPublicListView publicListings(ListingPublicListQuery query) {
        int page = query.page();
        if (page < 1 || page > MAX_PAGE) {
            throw new IllegalArgumentException("a page of the public list is 1 to " + MAX_PAGE);
        }
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        List<PublicListCandidate> shown = shownUpToTheCap(new PublicListCriteria(query.provinceCodeOrNull(),
                query.wardCodes(), query.rentFromOrNull(), query.rentToOrNull(), query.order()), now);
        int count = Math.min(shown.size(), MAX_COUNTED);
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(page * PAGE_SIZE, count);
        List<PublicListCandidate> slice = from < to ? shown.subList(from, to) : List.of();
        return new ListingPublicListView(cardsOf(slice), count, shown.size() > MAX_COUNTED,
                page < MAX_PAGE && shown.size() > page * PAGE_SIZE);
    }

    /**
     * E07S13-D8, E07S8-D9, E07S9-D1: the shown candidates of the criteria's places and rents in the criteria's order, at
     * most {@code MAX_COUNTED + 1}; every chunk is read with the same criteria.
     */
    private List<PublicListCandidate> shownUpToTheCap(PublicListCriteria criteria, Instant now) {
        LocalDate bound = FreshnessPolicy.earliestHoldingConfirmedOn(now);
        List<PublicListCandidate> shown = new ArrayList<>();
        PublicListCursor cursor = null;
        while (shown.size() <= MAX_COUNTED) {
            List<PublicListCandidate> chunk = listings.findPublicListCandidates(bound, criteria, cursor,
                    DisplayConditionsAssembler.MAX_ROWS);
            Map<String, FreshnessSummary> freshness = new HashMap<>();
            chunk.forEach(candidate -> freshness.put(candidate.row().listingId(), candidate.freshness()));
            List<ListingConditions> entries = assembler.fromOneRead(
                    chunk.stream().map(PublicListCandidate::row).toList(), freshness, now);
            if (!entries.stream().allMatch(ListingConditions::readable)) {
                throw new IllegalStateException("a listing's display facts could not be read");
            }
            for (int index = 0; index < chunk.size() && shown.size() <= MAX_COUNTED; index++) {
                PublicListCandidate candidate = chunk.get(index);
                // listing-publish BR-11, listing BR-4: the rule of a shown listing over the published terms
                if (ListingDisplayPolicy.liveReasons(entries.get(index).conditionsOrNull(), candidate.publishedTerms(),
                        now).isEmpty()) {
                    shown.add(candidate);
                }
            }
            if (chunk.size() < DisplayConditionsAssembler.MAX_ROWS) {
                break;
            }
            cursor = PublicListCursor.after(chunk.getLast());
        }
        return shown;
    }

    /**
     * E07S13-D6, D10: the cards of the page's slice, in its order, from the publications read by their codes. E07S9-D5
     * (listing-search BR-7): the three living conditions are those of the publication; pets only when they are allowed.
     */
    private List<ListingPublicCardView> cardsOf(List<PublicListCandidate> slice) {
        if (slice.isEmpty()) {
            return List.of();
        }
        Map<String, ListingPublication> byCode = new HashMap<>();
        for (ListingPublication publication : listings.findPublications(
                slice.stream().map(PublicListCandidate::code).toList())) {
            byCode.put(publication.code(), publication);
        }
        Map<String, WardFacts> wardsRead = new HashMap<>();
        List<ListingPublicCardView> cards = new ArrayList<>(slice.size());
        for (PublicListCandidate candidate : slice) {
            ListingPublication publication = byCode.get(candidate.code());
            if (publication == null) {
                throw new IllegalStateException("a shown listing's publication could not be read again");
            }
            WardFacts ward = wardOf(publication.provinceCodeOrNull(), publication.wardCodeOrNull(), wards, wardsRead);
            String wardNameOrNull = ward == null ? null : ward.wardName();
            String wardTypeOrNull = ward == null ? null : ward.wardType();
            ListingUrlWords words = ListingUrlWords.of(publication.propertyTypeOrNull(), publication.bedrooms(),
                    wardTypeOrNull, wardNameOrNull);
            cards.add(new ListingPublicCardView(publication.code(), words.value(), publication.propertyTypeOrNull(),
                    ward == null ? null : ward.provinceName(), wardNameOrNull, wardTypeOrNull, publication.bedrooms(),
                    publication.bathrooms(), publication.areaSqm(), publication.terms(), publication.title(),
                    candidate.freshness().confirmedOnOrNull(), publication.features().noSharedLandlord(),
                    publication.features().flexibleHours(), publication.features().petsOrNull() == Pets.ALLOWED));
        }
        return cards;
    }

    /**
     * The catalog's ward of a shown publication's place codes, or null when it records no ward (a legacy unit, no read).
     * A ward code already read in this answer is not read again (listing-search E07-S13 spec E07S13-D10). A ward the
     * catalog does not hold, or holds in another province, fails closed (listing-detail E07-S1 spec E07S1-D2); the
     * messages name no code. The sitemap feed asks it too (E07-S4 spec E07S4-D8).
     */
    static WardFacts wardOf(String provinceCodeOrNull, String wardCodeOrNull, WardCatalogPort wards,
                            Map<String, WardFacts> wardsRead) {
        if (wardCodeOrNull == null) {
            return null;
        }
        WardFacts ward = wardsRead.get(wardCodeOrNull);
        if (ward == null) {
            ward = wards.ward(wardCodeOrNull)
                    .orElseThrow(() -> new IllegalStateException("a shown listing's ward is in the catalog"));
            wardsRead.put(wardCodeOrNull, ward);
        }
        if (!provinceCodeOrNull.equals(ward.provinceCode())) {
            throw new IllegalStateException("a shown listing's ward lies in its province");
        }
        return ward;
    }
}
