package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Composes the display facts of a listing (listing-publish E06-S6 spec E06S6-D4; ADR-012 decision 2, read 1) from E05,
 * property and the listing's freshness summary, in its caller's transaction (no {@code @Transactional} of its own). For
 * a command it reads E05's answer under the share lock of the agreement row first, after the caller locked the listing
 * row (lock order: the listing row, then the agreement row), then E05's terms, then property's availability, then the
 * freshness summary; for a read, E05's review answer without a lock. E05's reason groups are read by code and an
 * unknown one fails; E05's terms in effect go through the one conversion of E06S6-D20; no E05 answer reads as not
 * allowed with {@code NO_AGREEMENT}; a unit property does not know has no availability, and an availability property
 * sends that listing does not know fails. Nothing of what it reads is logged.
 */
@Component
public class DisplayConditionsAssembler {

    /** listing-publish E06-S7c spec E06S7c-D3: the rows of one set read, E05's bound of pairs per call. */
    static final int MAX_ROWS = AdvertisingRightPort.MAX_PAIRS;

    private final AdvertisingRightPort rights;
    private final UnitInventoryPort units;
    private final ListingDomainRepository listings;

    public DisplayConditionsAssembler(AdvertisingRightPort rights, UnitInventoryPort units,
                                      ListingDomainRepository listings) {
        this.rights = rights;
        this.units = units;
        this.listings = listings;
    }

    /**
     * The facts of a command, E05 read under its share lock (E06S6-D5 step (9)): the answer, the terms, the unit and
     * the stored freshness summary, in that order.
     *
     * @throws IllegalStateException for an E05 group, availability code or terms listing does not know
     */
    public DisplayConditions underShareLock(ListingRow row, ListingState state, Instant now) {
        Advertising advertising = lockedAdvertising(row, now);
        Unit unit = unitOf(row.unitId());
        FreshnessSummary freshness = listings.findFreshnessSummary(row.listingId());
        return conditions(state, advertising, unit, freshness);
    }

    /**
     * The facts of a valid freshness record that tries the put live (E06S6-D7): as {@link #underShareLock(ListingRow,
     * ListingState, Instant)}, with the summary the record moves to in place of the stored one, which it does not read.
     */
    public DisplayConditions underShareLock(ListingRow row, ListingState state, FreshnessSummary freshness,
                                            Instant now) {
        Advertising advertising = lockedAdvertising(row, now);
        Unit unit = unitOf(row.unitId());
        return conditions(state, advertising, unit, freshness);
    }

    /**
     * The facts of a read of one listing (E06S6-D11): E05's review answer without a lock, its groups and its terms in
     * effect, and the unit, both from one read (SV-362, as {@link #fromOneRead(List, Map, Instant)}), then the freshness
     * summary.
     *
     * @throws IllegalStateException for an E05 group or availability code listing does not know, or outside a
     *                               transaction at {@code REPEATABLE_READ}
     */
    public DisplayConditions fromOneRead(ListingRow row, ListingState state, Instant now) {
        return withoutLockAndSources(row, state, now).conditionsOrNull();
    }

    /**
     * The facts of the public detail read (listing-detail E07-S3 spec E07S3-D5): those of {@link #fromOneRead(ListingRow,
     * ListingState, Instant)} with the unit's usable survey sources. A unit property does not know has no availability and
     * no sources.
     *
     * @throws IllegalStateException for an E05 group or availability code listing does not know, or outside a
     *                               transaction at {@code REPEATABLE_READ}
     */
    public ListingConditions withoutLockAndSources(ListingRow row, ListingState state, Instant now) {
        UnitDisplayFacts read = rights.displayFacts(List.of(new UnitAgreementPair(row.unitId(), row.agreementId())),
                now);
        Optional<AdvertisingReviewFacts> review = read.reviews().stream().findFirst();
        Advertising advertising = review.map(facts -> reviewed(facts, now)).orElse(Advertising.NONE);
        Optional<UnitAvailabilityFacts> unitFacts = of(row.unitId(), read.units());
        Unit unit = unitFacts.map(DisplayConditionsAssembler::unitOf).orElse(Unit.UNKNOWN);
        FreshnessSummary freshness = listings.findFreshnessSummary(row.listingId());
        return new ListingConditions(row.listingId(), conditions(state, advertising, unit, freshness),
                unitFacts.map(UnitAvailabilityFacts::usableSourceIds).orElse(List.of()),
                review.map(AdvertisingReviewFacts::endDateOrNull).orElse(null), photosOf(review.orElse(null)));
    }

    /**
     * The facts of a set of listings for the listing job (listing-publish E06-S7c spec E06S7c-D3; ADR-012 decision 2, set
     * reads): one {@code reviews} call with each distinct (unit, agreement) pair and one {@code availability} call with
     * each distinct unit, in first-seen order, without a lock; each answer then mapped to every row that holds its key,
     * as {@link #fromOneRead(ListingRow, ListingState, Instant)} maps its facts for one, with the row's stored state and the
     * summary of the map. One entry per row, in the rows' order. A fact of a row listing does not know (an E05 group, an
     * availability, terms outside their bounds) empties only that row's entry; a port's failure, or a key a port answers
     * twice, fails the whole set.
     * <p>
     * The two reads stay two for the job, whose transaction is no snapshot (SV-362): it reads in READ COMMITTED, and its
     * second read sees a unit that was taken after the first. A caller that reads one snapshot uses {@link
     * #fromOneRead(List, Map, Instant)}.
     *
     * @throws IllegalArgumentException more than {@link #MAX_ROWS} rows, or a row whose listing is not a key of the map,
     *                                  before any read
     * @throws IllegalStateException    a port answered one pair or one unit twice
     */
    public List<ListingConditions> withoutLock(List<ListingRow> rows, Map<String, FreshnessSummary> freshnessByListing,
                                               Instant now) {
        return entriesOf(rows, freshnessByListing, now, pairs -> new UnitDisplayFacts(rights.reviews(pairs, now),
                units.availability(pairs.stream().map(UnitAgreementPair::unitId).distinct().toList())));
    }

    /**
     * The facts of a set of listings for a read of the public or of the staff (SV-362): the entries of {@link
     * #withoutLock(List, Map, Instant)}, its bounds and its failures, with E05's answers and the units from one read of
     * property instead of two. One read answers what two would, because its caller reads one snapshot from its first
     * statement on: a change committed in between was never seen by the second either.
     *
     * @throws IllegalStateException also outside a transaction at {@code REPEATABLE_READ}
     */
    public List<ListingConditions> fromOneRead(List<ListingRow> rows, Map<String, FreshnessSummary> freshnessByListing,
                                               Instant now) {
        return entriesOf(rows, freshnessByListing, now, pairs -> rights.displayFacts(pairs, now));
    }

    /** The entries of the rows from what the read answers for their distinct pairs, in first-seen order. */
    private static List<ListingConditions> entriesOf(List<ListingRow> rows,
                                                     Map<String, FreshnessSummary> freshnessByListing, Instant now,
                                                     Function<List<UnitAgreementPair>, UnitDisplayFacts> read) {
        if (rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("at most " + MAX_ROWS + " listings a set read");
        }
        for (ListingRow row : rows) {
            if (!freshnessByListing.containsKey(row.listingId())) {
                throw new IllegalArgumentException("each listing of a set read comes with its freshness summary");
            }
        }
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<UnitAgreementPair> pairs = new LinkedHashSet<>();
        for (ListingRow row : rows) {
            pairs.add(new UnitAgreementPair(row.unitId(), row.agreementId()));
        }
        UnitDisplayFacts facts = read.apply(List.copyOf(pairs));
        Map<UnitAgreementPair, AdvertisingReviewFacts> reviews = indexed(facts.reviews(),
                review -> new UnitAgreementPair(review.unitId(), review.agreementId()));
        Map<String, UnitAvailabilityFacts> availability = indexed(facts.units(), UnitAvailabilityFacts::unitId);
        List<ListingConditions> entries = new ArrayList<>(rows.size());
        for (ListingRow row : rows) {
            entries.add(entryOf(row, reviews.get(new UnitAgreementPair(row.unitId(), row.agreementId())),
                    availability.get(row.unitId()), freshnessByListing.get(row.listingId()), now));
        }
        return List.copyOf(entries);
    }

    /**
     * One row's entry; a fact listing does not know leaves it without facts (fail closed, E06S1-D9). E05's end date is
     * read as it is, so it stays in an entry without facts too (listing-publish E06-S16a spec E06S16a-D3); the photo
     * labels do not (listing-publish E06-S14 spec 5.6).
     */
    private static ListingConditions entryOf(ListingRow row, AdvertisingReviewFacts reviewOrNull,
                                             UnitAvailabilityFacts unitOrNull, FreshnessSummary freshness,
                                             Instant now) {
        LocalDate endDateOrNull = reviewOrNull == null ? null : reviewOrNull.endDateOrNull();
        try {
            Advertising advertising = reviewOrNull == null ? Advertising.NONE : reviewed(reviewOrNull, now);
            Unit unit = unitOrNull == null ? Unit.UNKNOWN : unitOf(unitOrNull);
            return new ListingConditions(row.listingId(), conditions(row.storedState(), advertising, unit, freshness),
                    unitOrNull == null ? List.of() : unitOrNull.usableSourceIds(), endDateOrNull,
                    photosOf(reviewOrNull));
        } catch (IllegalStateException e) {
            return new ListingConditions(row.listingId(), null, List.of(), endDateOrNull, PhotoDisplayScope.NONE);
        }
    }

    /** The photo labels E05's review answer lets the public see now; none where it answers nothing. */
    private static PhotoDisplayScope photosOf(AdvertisingReviewFacts reviewOrNull) {
        return reviewOrNull == null ? PhotoDisplayScope.NONE
                : new PhotoDisplayScope(reviewOrNull.interiorPhotos(), reviewOrNull.exteriorPhotos());
    }

    /** A port's answers by their key; a key answered twice is a broken port (java-core.md: duplicates on purpose). */
    private static <K, V> Map<K, V> indexed(List<V> answers, Function<V, K> keyOf) {
        Map<K, V> byKey = new HashMap<>();
        for (V answer : answers) {
            if (byKey.putIfAbsent(keyOf.apply(answer), answer) != null) {
                throw new IllegalStateException("a port answered one key twice");
            }
        }
        return byKey;
    }

    /** E05's review answer as the display facts read it: groups by code, terms in effect through E06S6-D20. */
    private static Advertising reviewed(AdvertisingReviewFacts facts, Instant now) {
        return new Advertising(facts.ended(), facts.allowed(), groupsOf(facts.reasonGroups()),
                ListingCommandService.inEffectSnapshotOrNull(facts.inEffectOrNull(), now));
    }

    private Advertising lockedAdvertising(ListingRow row, Instant now) {
        Optional<AdvertisingAnswerFacts> answer = rights.answerUnderShareLock(row.unitId(), row.agreementId(), now);
        Optional<AgreementTermsFacts> terms = rights.terms(row.unitId(), row.agreementId(), now);
        RevisionTerms inEffect = terms.map(facts -> ListingCommandService.inEffectSnapshotOrNull(facts.inEffectOrNull(),
                now)).orElse(null);
        return answer
                .map(facts -> new Advertising(facts.ended(), facts.allowed(), groupsOf(facts.reasonGroups()), inEffect))
                .orElse(new Advertising(false, false, List.of(AgreementReasonGroup.NO_AGREEMENT), inEffect));
    }

    private Unit unitOf(String unitId) {
        return availabilityOf(unitId).map(DisplayConditionsAssembler::unitOf).orElse(Unit.UNKNOWN);
    }

    /** property's answer for one unit, read once; empty for a unit property does not know. */
    private Optional<UnitAvailabilityFacts> availabilityOf(String unitId) {
        return of(unitId, units.availability(List.of(unitId)));
    }

    private static Optional<UnitAvailabilityFacts> of(String unitId, List<UnitAvailabilityFacts> answered) {
        return answered.stream().filter(facts -> unitId.equals(facts.unitId())).findFirst();
    }

    private static Unit unitOf(UnitAvailabilityFacts facts) {
        return new Unit(UnitAvailability.ofCode(facts.availabilityOrNull()), facts.availabilityDiffers());
    }

    private static List<AgreementReasonGroup> groupsOf(List<String> codes) {
        return codes.stream().map(AgreementReasonGroup::ofCode).toList();
    }

    private static DisplayConditions conditions(ListingState state, Advertising advertising, Unit unit,
                                                FreshnessSummary freshness) {
        return new DisplayConditions(state, advertising.ended(), advertising.allowed(), advertising.groups(),
                advertising.termsInEffectOrNull(), unit.availabilityOrNull(), unit.differs(), freshness);
    }

    /** E05's part of the facts; no answer reads as not allowed with {@code NO_AGREEMENT}. */
    private record Advertising(boolean ended, boolean allowed, List<AgreementReasonGroup> groups,
                               RevisionTerms termsInEffectOrNull) {

        static final Advertising NONE = new Advertising(false, false, List.of(AgreementReasonGroup.NO_AGREEMENT),
                null);

        @Override
        public String toString() {
            return "Advertising[hidden]";
        }
    }

    /** property's part of the facts; a unit property does not know has no availability. */
    private record Unit(UnitAvailability availabilityOrNull, boolean differs) {

        static final Unit UNKNOWN = new Unit(null, false);
    }
}
