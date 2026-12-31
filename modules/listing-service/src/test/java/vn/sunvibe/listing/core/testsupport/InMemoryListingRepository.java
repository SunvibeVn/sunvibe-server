package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.OpenListingExistsException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopChange;
import vn.sunvibe.listing.core.domain.model.listing.TakedownHandling;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.repository.EarlierListing;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.listing.core.domain.repository.ListingRevisionPage;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.ListingRowPage;
import vn.sunvibe.listing.core.domain.repository.PublicListCandidate;
import vn.sunvibe.listing.core.domain.repository.PublicListCriteria;
import vn.sunvibe.listing.core.domain.repository.PublicListCursor;
import vn.sunvibe.listing.core.domain.repository.PublicationCandidate;
import vn.sunvibe.listing.core.domain.repository.ReconfirmationCandidate;
import vn.sunvibe.listing.core.domain.repository.ReviewCandidate;
import vn.sunvibe.listing.core.domain.repository.SitemapCandidate;
import vn.sunvibe.listing.core.domain.repository.TakedownEntry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * In-memory listings for the service tests: keeps what was inserted or put, records each call, and can be told to
 * refuse the next insert as the open-listing index does or to report codes as taken.
 */
public class InMemoryListingRepository implements ListingDomainRepository {

    /** The order of a unit's listings by creation: created time, then id (E06S9-D10). */
    private static final Comparator<Listing> EARLIER_ORDER = Comparator.comparing(Listing::createdAt)
            .thenComparing(Listing::id);
    /** The public list's order (E07S13-D8): confirmation date descending, put-live time descending, code ascending. */
    private static final Comparator<PublicListCandidate> PUBLIC_LIST_ORDER = Comparator
            .comparing((PublicListCandidate candidate) -> candidate.freshness().confirmedOnOrNull()).reversed()
            .thenComparing(Comparator.comparing(PublicListCandidate::wentLiveAt).reversed())
            .thenComparing(PublicListCandidate::code);

    private final List<Listing> stored = new ArrayList<>();
    private final List<Listing> inserted = new ArrayList<>();
    private final Set<String> takenCodes = new HashSet<>();
    private final List<String> calls = new ArrayList<>();
    private final List<ListingHistoryEntry> writtenHistory = new ArrayList<>();
    private final Map<String, FreshnessSummary> summaries = new HashMap<>();
    private final Map<String, FreshnessRecord> latestRecords = new HashMap<>();
    private final List<FreshnessRecord> writtenRecords = new ArrayList<>();
    private final List<ReconfirmationCandidate> candidates = new ArrayList<>();
    private final List<RevisionDecision> writtenDecisions = new ArrayList<>();
    private final Map<String, Set<String>> authors = new HashMap<>();
    private final List<ReviewCandidate> reviewCandidates = new ArrayList<>();
    private final Map<String, ListingPublication> publications = new HashMap<>();
    private final Map<String, PublicFingerprint> fingerprints = new HashMap<>();
    private final Map<String, Instant> publicChangedAts = new HashMap<>();
    private final List<Instant> markedTimes = new ArrayList<>();
    private final List<Map.Entry<String, Instant>> claims = new ArrayList<>();
    private final Map<String, OpenStops> openStops = new HashMap<>();
    private final List<StopChange> stopWrites = new ArrayList<>();
    private final Map<String, ArchiveRecord> archives = new HashMap<>();
    private final List<TakedownRecord> takedowns = new ArrayList<>();
    private final Map<String, TakedownHandling> handlings = new java.util.LinkedHashMap<>();
    private final Map<String, List<ListingHistoryEntry>> histories = new HashMap<>();
    private boolean refuseNextInsertAsOpen;
    private boolean loseFingerprintWrites;
    private int publicListCandidateReads;
    private String leaseToken;
    private Instant leaseUntil;
    private DraftPhotos draftPhotos = DraftPhotos.NONE;

    /** Stores a listing as if an earlier command had, without recording an insert. */
    public void put(Listing listing) {
        stored.add(listing);
    }

    /** {@link #put} in place of the listing of the same id, as a later command leaves it. */
    public void replace(Listing listing) {
        stored.removeIf(former -> former.id().equals(listing.id()));
        stored.add(listing);
    }

    public void takeCodes(String... codes) {
        takenCodes.addAll(List.of(codes));
    }

    public void refuseNextInsertAsOpen() {
        refuseNextInsertAsOpen = true;
    }

    /** The listings this repository was asked to insert, in order. */
    public List<Listing> inserted() {
        return List.copyOf(inserted);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public void insert(Listing listing) {
        calls.add("insert " + listing.id());
        if (refuseNextInsertAsOpen) {
            refuseNextInsertAsOpen = false;
            throw new OpenListingExistsException();
        }
        inserted.add(listing);
        stored.add(listing);
    }

    @Override
    public Optional<ListingRow> findRow(String listingId) {
        calls.add("findRow " + listingId);
        return stored.stream().filter(listing -> listing.id().equals(listingId)).findFirst()
                .map(InMemoryListingRepository::toRow);
    }

    @Override
    public ListingRevisionPage findNewestRevisions(String listingId, int limit) {
        calls.add("findNewestRevisions " + listingId + " " + limit);
        List<ListingRevision> newest = stored.stream().filter(listing -> listing.id().equals(listingId))
                .flatMap(listing -> listing.revisions().stream())
                .sorted(Comparator.comparingInt(ListingRevision::revisionNo).reversed())
                .toList();
        return new ListingRevisionPage(newest.stream().limit(limit).toList(), newest.size() > limit);
    }

    @Override
    public ListingRowPage findNewestByAgreement(String agreementId, int limit) {
        calls.add("findNewestByAgreement " + agreementId + " " + limit);
        List<ListingRow> newest = stored.stream().filter(listing -> listing.agreementId().equals(agreementId))
                .map(InMemoryListingRepository::toRow)
                .sorted(Comparator.comparing(ListingRow::createdAt).thenComparing(ListingRow::listingId).reversed())
                .toList();
        return new ListingRowPage(newest.stream().limit(limit).toList(), newest.size() > limit);
    }

    @Override
    public boolean hasOpen(String agreementId) {
        calls.add("hasOpen " + agreementId);
        return stored.stream().anyMatch(listing -> listing.agreementId().equals(agreementId)
                && listing.state() != ListingState.ARCHIVED);
    }

    @Override
    public boolean existsByCode(String code) {
        calls.add("existsByCode " + code);
        return takenCodes.contains(code) || stored.stream().anyMatch(listing -> listing.code().value().equals(code));
    }

    /** The working set as the adapter loads it: the open revision and the target, and the greatest number. */
    @Override
    public Optional<Listing> findForCommand(String listingId, Integer targetRevisionNoOrNull) {
        calls.add("findForCommand " + listingId + " " + targetRevisionNoOrNull);
        return stored(listingId).map(listing -> Listing.loadForCommand(listing.id(), listing.code(), listing.unitId(),
                listing.transactionType(), listing.agreementId(), listing.state(), listing.createdBy(),
                listing.createdAt(), listing.updatedAt(), listing.rowVersion(),
                listing.revisions().stream().mapToInt(ListingRevision::revisionNo).max().orElse(0),
                listing.revisions().stream()
                        .filter(revision -> revision.status() == RevisionStatus.DRAFT
                                || revision.status() == RevisionStatus.PENDING_REVIEW
                                || targetRevisionNoOrNull != null && revision.revisionNo() == targetRevisionNoOrNull)
                        .toList()));
    }

    @Override
    public Optional<ListingRevision> findRevision(String listingId, int revisionNo) {
        calls.add("findRevision " + listingId + " " + revisionNo);
        return stored(listingId).flatMap(listing -> listing.revisions().stream()
                .filter(revision -> revision.revisionNo() == revisionNo).findFirst());
    }

    @Override
    public Optional<UnitSnapshot> findLiveUnitSnapshot(String listingId) {
        calls.add("findLiveUnitSnapshot " + listingId);
        return stored(listingId).flatMap(listing -> listing.revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.LIVE)
                .map(ListingRevision::unitSnapshotOrNull).findFirst());
    }

    @Override
    public Optional<Integer> findOpenRevisionNo(String listingId) {
        calls.add("findOpenRevisionNo " + listingId);
        return stored(listingId).flatMap(listing -> listing.revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.DRAFT
                        || revision.status() == RevisionStatus.PENDING_REVIEW)
                .map(ListingRevision::revisionNo).findFirst());
    }

    /**
     * Enforces the row version and the one-open rule as the adapter and the unique index do, then stores the listing
     * with its state, its changed revisions, the version plus one and the pending history, and applies its pending stop
     * change (E06S8-P7).
     */
    @Override
    public void update(Listing listing) {
        calls.add("update " + listing.id());
        Listing current = stored(listing.id()).orElseThrow(ListingChangedException::new);
        if (current.rowVersion() != listing.rowVersion()) {
            throw new ListingChangedException();
        }
        OpenStops nextStops = afterStopChange(listing);
        // E06S9-P7: the primary keys of the archive and handling tables refuse a second row, as a concurrent change
        if (listing.pendingStopChange().orElse(null) instanceof StopChange.Archived && archives.containsKey(listing.id())) {
            throw new ListingChangedException();
        }
        if (listing.pendingHandlings().stream().anyMatch(handling -> handlings.containsKey(handling.takedownId()))) {
            throw new ListingChangedException();
        }
        store(current, listing, listing.updatedAt());
        writePublication(listing);
        writtenHistory.addAll(listing.pendingHistory());
        writtenDecisions.addAll(listing.pendingDecisions());
        openStops.put(listing.id(), nextStops);
        listing.pendingStopChange().ifPresent(stopWrites::add);
        listing.pendingStopChange().ifPresent(this::keepTakedowns);
        if (listing.pendingStopChange().orElse(null) instanceof StopChange.Archived archived) {
            archives.put(listing.id(), archived.archive());
            fingerprints.remove(listing.id());
        }
        listing.pendingHandlings().forEach(handling -> handlings.put(handling.takedownId(), handling));
    }

    /** The takedowns a stop change opened or closed, kept beside those {@link #putTakedown} put. */
    private void keepTakedowns(StopChange change) {
        if (change instanceof StopChange.TakedownOpened opened) {
            takedowns.add(opened.takedown());
        }
        if (change instanceof StopChange.TakedownClosed closed) {
            takedowns.removeIf(takedown -> takedown.id().equals(closed.takedown().id()));
            takedowns.add(closed.takedown());
        }
    }

    /** E06S9-P7: the working set of an archive: every Draft, Pending review, Approved and Live revision. */
    @Override
    public Optional<Listing> findForArchive(String listingId) {
        calls.add("findForArchive " + listingId);
        return stored(listingId).map(listing -> Listing.loadForCommand(listing.id(), listing.code(), listing.unitId(),
                listing.transactionType(), listing.agreementId(), listing.state(), listing.createdBy(),
                listing.createdAt(), listing.updatedAt(), listing.rowVersion(),
                listing.revisions().stream().mapToInt(ListingRevision::revisionNo).max().orElse(0),
                listing.revisions().stream()
                        .filter(revision -> revision.status() == RevisionStatus.DRAFT
                                || revision.status() == RevisionStatus.PENDING_REVIEW
                                || revision.status() == RevisionStatus.APPROVED
                                || revision.status() == RevisionStatus.LIVE)
                        .toList()));
    }

    @Override
    public Optional<ArchiveRecord> findArchive(String listingId) {
        calls.add("findArchive " + listingId);
        return Optional.ofNullable(archives.get(listingId));
    }

    @Override
    public List<ListingRow> findUnarchivedOfUnit(String unitId) {
        calls.add("findUnarchivedOfUnit " + unitId);
        return stored.stream()
                .filter(listing -> listing.unitId().equals(unitId) && listing.state() != ListingState.ARCHIVED)
                .map(InMemoryListingRepository::toRow)
                .sorted(Comparator.comparing(ListingRow::listingId))
                .toList();
    }

    @Override
    public List<ListingRow> findUnarchivedAfter(String afterListingIdOrNull, int limit) {
        calls.add("findUnarchivedAfter " + afterListingIdOrNull + " " + limit);
        return stored.stream()
                .filter(listing -> listing.state() != ListingState.ARCHIVED)
                .filter(listing -> afterListingIdOrNull == null || listing.id().compareTo(afterListingIdOrNull) > 0)
                .map(InMemoryListingRepository::toRow)
                .sorted(Comparator.comparing(ListingRow::listingId))
                .limit(limit)
                .toList();
    }

    @Override
    public List<TakedownMark> findOpenTakedownMarks(String listingId) {
        calls.add("findOpenTakedownMarks " + listingId);
        return marksOf(listingId);
    }

    /** No call is recorded for no id, as the adapter sends no statement. */
    @Override
    public Set<String> findMarkedListingIds(Collection<String> listingIds) {
        if (listingIds.isEmpty()) {
            return Set.of();
        }
        calls.add("findMarkedListingIds " + List.copyOf(listingIds));
        Set<String> marked = new HashSet<>();
        listingIds.stream().filter(id -> !marksOf(id).isEmpty()).forEach(marked::add);
        return marked;
    }

    @Override
    public List<EarlierListing> findEarlierListings(String listingId, int limit) {
        calls.add("findEarlierListings " + listingId + " " + limit);
        return earlierThan(listingId).stream()
                .sorted(EARLIER_ORDER.reversed())
                .limit(limit)
                .map(listing -> new EarlierListing(toRow(listing), archives.get(listing.id())))
                .toList();
    }

    /** No call is recorded for no id, as the adapter sends no statement. */
    @Override
    public Map<String, List<TakedownEntry>> findTakedowns(Collection<String> listingIds, int perListing) {
        if (listingIds.isEmpty()) {
            return Map.of();
        }
        calls.add("findTakedowns " + List.copyOf(listingIds) + " " + perListing);
        Map<String, List<TakedownEntry>> answer = new HashMap<>();
        for (String listingId : listingIds) {
            List<TakedownEntry> entries = allTakedowns().stream()
                    .filter(takedown -> takedown.listingId().equals(listingId))
                    .sorted(Comparator.comparing(TakedownRecord::takenDownAt).thenComparing(TakedownRecord::id).reversed())
                    .limit(perListing)
                    .map(takedown -> new TakedownEntry(takedown, handlings.containsKey(takedown.id())))
                    .toList();
            if (!entries.isEmpty()) {
                answer.put(listingId, entries);
            }
        }
        return answer;
    }

    @Override
    public List<ListingRow> findOpenTakedownListings(String beforeListingIdOrNull, int limit) {
        calls.add("findOpenTakedownListings " + beforeListingIdOrNull + " " + limit);
        Set<String> open = new HashSet<>();
        allTakedowns().stream().filter(TakedownRecord::open)
                .filter(takedown -> !handlings.containsKey(takedown.id()))
                .forEach(takedown -> open.add(takedown.listingId()));
        return stored.stream()
                .filter(listing -> open.contains(listing.id()))
                .filter(listing -> beforeListingIdOrNull == null || listing.id().compareTo(beforeListingIdOrNull) < 0)
                .map(InMemoryListingRepository::toRow)
                .sorted(Comparator.comparing(ListingRow::listingId).reversed())
                .limit(limit)
                .toList();
    }

    /**
     * The stored listings as the candidate statement reads them (listing-publish E06S16a-D4, D5): the row, the freshness
     * summary, the live revision's terms and the publication flag, kept when they {@link #meets} the criteria with their
     * open mark, below the cursor in listing id descending order, at most {@code limit}.
     */
    @Override
    public List<ListingListCandidate> findListCandidates(ListingListCriteria criteria, String beforeListingIdOrNull,
                                                         int limit) {
        calls.add("findListCandidates " + criteria + " " + beforeListingIdOrNull + " " + limit);
        return stored.stream()
                .filter(listing -> beforeListingIdOrNull == null || listing.id().compareTo(beforeListingIdOrNull) < 0)
                .sorted(Comparator.comparing(Listing::id).reversed())
                .map(this::candidateOf)
                // the open mark is read only when a condition asks for it; meets ignores it otherwise
                .filter(candidate -> meets(criteria, candidate, criteria.takedownMarkedOrNull() != null
                        && !marksOf(candidate.row().listingId()).isEmpty()))
                .limit(limit)
                .toList();
    }

    /** The stored listing of that code as the candidate statement reads it, or empty (listing-detail E07S15b-D7). */
    @Override
    public Optional<ListingListCandidate> findListCandidateByCode(String code) {
        calls.add("findListCandidateByCode " + code);
        return stored.stream()
                .filter(listing -> listing.code().value().equals(code))
                .findFirst()
                .map(this::candidateOf);
    }

    /** A stored listing as the candidate statement reads it: row, freshness, live terms and publication flag. */
    private ListingListCandidate candidateOf(Listing listing) {
        return new ListingListCandidate(toRow(listing),
                summaries.getOrDefault(listing.id(), FreshnessSummary.none()),
                listing.revisions().stream().filter(revision -> revision.status() == RevisionStatus.LIVE)
                        .map(ListingRevision::termsOrNull).filter(Objects::nonNull).findFirst().orElse(null),
                publications.containsKey(listing.id()));
    }

    /**
     * D5's SQL conditions in Java: whether a listing with that row, freshness, live terms, publication flag and open mark
     * meets every condition the criteria set. The freshness condition is the SQL's
     * {@code (latest valid AND confirmed on >= bound) IS NOT TRUE}, so a null column meets it.
     */
    public static boolean meets(ListingListCriteria criteria, ListingListCandidate candidate, boolean openMark) {
        ListingState storedState = candidate.row().storedState();
        LocalDate confirmedOn = candidate.freshness().confirmedOnOrNull();
        boolean freshnessHoldsInSql = Boolean.TRUE.equals(candidate.freshness().latestValidOrNull())
                && confirmedOn != null && criteria.notFreshBoundOrNull() != null
                && !confirmedOn.isBefore(criteria.notFreshBoundOrNull());
        return (criteria.storedStateOrNull() == null || storedState == criteria.storedStateOrNull())
                && (!criteria.storedNotArchived() || storedState != ListingState.ARCHIVED)
                && (!criteria.withPublication() || candidate.published())
                && (!criteria.withLiveRevision() || candidate.liveTermsOrNull() != null)
                && (criteria.notFreshBoundOrNull() == null || !freshnessHoldsInSql)
                && (criteria.confirmedOnOrBeforeOrNull() == null
                        || confirmedOn != null && !confirmedOn.isAfter(criteria.confirmedOnOrBeforeOrNull()))
                && (criteria.takedownMarkedOrNull() == null || criteria.takedownMarkedOrNull() == openMark);
    }

    /**
     * The listing's rows of {@link #putHistory} by (time, id) descending, after that row of the listing when an id is
     * given; none for another listing's row or an unknown id (listing-publish E06S16a-D6).
     */
    @Override
    public List<ListingHistoryEntry> findHistory(String listingId, String afterEntryIdOrNull, int limit) {
        calls.add("findHistory " + listingId + " " + afterEntryIdOrNull + " " + limit);
        Comparator<ListingHistoryEntry> newestFirst = Comparator.comparing(ListingHistoryEntry::occurredAt)
                .thenComparing(ListingHistoryEntry::id).reversed();
        List<ListingHistoryEntry> rows = histories.getOrDefault(listingId, List.of());
        if (afterEntryIdOrNull == null) {
            return rows.stream().sorted(newestFirst).limit(limit).toList();
        }
        Optional<ListingHistoryEntry> after = rows.stream()
                .filter(entry -> entry.id().equals(afterEntryIdOrNull)).findFirst();
        if (after.isEmpty()) {
            return List.of();
        }
        return rows.stream()
                .filter(entry -> newestFirst.compare(entry, after.get()) > 0)
                .sorted(newestFirst)
                .limit(limit)
                .toList();
    }

    /** History rows of a listing as if earlier commands had written them; nothing is recorded. */
    public void putHistory(String listingId, ListingHistoryEntry... entries) {
        histories.computeIfAbsent(listingId, id -> new ArrayList<>()).addAll(List.of(entries));
    }

    /** An archive record as if an earlier archive had stored it; nothing is recorded. */
    public void putArchive(String listingId, ArchiveRecord record) {
        archives.put(listingId, record);
    }

    /** A takedown of any listing, open or closed, as the stop commands or SQL left it; nothing is recorded. */
    public void putTakedown(TakedownRecord record) {
        takedowns.removeIf(takedown -> takedown.id().equals(record.id()));
        takedowns.add(record);
    }

    /** A handling row as if an earlier approval had written it; nothing is recorded. */
    public void putHandling(TakedownHandling handling) {
        handlings.put(handling.takedownId(), handling);
    }

    /** The archive records stored, by listing id. */
    public Map<String, ArchiveRecord> archives() {
        return Map.copyOf(archives);
    }

    /** The handlings stored, in the order they were written. */
    public List<TakedownHandling> handlings() {
        return List.copyOf(handlings.values());
    }

    /** E06S9-D10: the open, unhandled takedowns of the earlier listings of the unit and mode, by (time, id). */
    private List<TakedownMark> marksOf(String listingId) {
        Map<String, Listing> earlier = new HashMap<>();
        earlierThan(listingId).forEach(listing -> earlier.put(listing.id(), listing));
        return allTakedowns().stream()
                .filter(TakedownRecord::open)
                .filter(takedown -> earlier.containsKey(takedown.listingId()))
                .filter(takedown -> !handlings.containsKey(takedown.id()))
                .sorted(Comparator.comparing(TakedownRecord::takenDownAt).thenComparing(TakedownRecord::id))
                .map(takedown -> new TakedownMark(takedown.id(), takedown.listingId(),
                        earlier.get(takedown.listingId()).code(), takedown.reasonGroup(), takedown.note(),
                        takedown.takenDownBy(), takedown.takenDownAt()))
                .toList();
    }

    /** The other stored listings of the listing's unit and mode created before it, by (created time, id). */
    private List<Listing> earlierThan(String listingId) {
        Optional<Listing> listing = stored(listingId);
        if (listing.isEmpty()) {
            return List.of();
        }
        Listing self = listing.get();
        return stored.stream()
                .filter(other -> other.unitId().equals(self.unitId())
                        && other.transactionType() == self.transactionType()
                        && EARLIER_ORDER.compare(other, self) < 0)
                .toList();
    }

    /** The takedowns {@link #putTakedown} put or the updates wrote, and the open ones {@link #putOpenStops} holds. */
    private List<TakedownRecord> allTakedowns() {
        Map<String, TakedownRecord> byId = new java.util.LinkedHashMap<>();
        takedowns.forEach(takedown -> byId.put(takedown.id(), takedown));
        openStops.values().stream().map(OpenStops::takedownOrNull).filter(Objects::nonNull)
                .forEach(takedown -> byId.putIfAbsent(takedown.id(), takedown));
        return List.copyOf(byId.values());
    }

    /** The listing row's version as the lock answers it; a test subclass may answer another (E06S6-D5 step (8)). */
    @Override
    public Optional<Long> lockRow(String listingId) {
        calls.add("lockRow " + listingId);
        return lockedVersion(listingId);
    }

    /** The stored row version; override to answer what a concurrent command left behind the lock. */
    protected Optional<Long> lockedVersion(String listingId) {
        return stored(listingId).map(Listing::rowVersion);
    }

    /** What {@link #putDraftPhotos} set for every revision; none by default. */
    @Override
    public DraftPhotos findDraftPhotos(String listingId, int revisionNo, Instant now) {
        calls.add("findDraftPhotos " + listingId + " " + revisionNo + " " + now);
        return draftPhotos;
    }

    /** The photos the next reads find in a Draft (listing-publish E06-S11 spec 5.4). */
    public void putDraftPhotos(DraftPhotos photos) {
        draftPhotos = photos;
    }

    @Override
    public Optional<Integer> findApprovedRevisionNo(String listingId) {
        calls.add("findApprovedRevisionNo " + listingId);
        return stored(listingId).flatMap(listing -> listing.revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.APPROVED)
                .map(ListingRevision::revisionNo).findFirst());
    }

    /** The working set of a put live as the adapter loads it: the target, the approved and the live revisions. */
    @Override
    public Optional<Listing> findForPutLive(String listingId, Integer targetRevisionNoOrNull) {
        calls.add("findForPutLive " + listingId + " " + targetRevisionNoOrNull);
        return stored(listingId).map(listing -> Listing.loadForCommand(listing.id(), listing.code(), listing.unitId(),
                listing.transactionType(), listing.agreementId(), listing.state(), listing.createdBy(),
                listing.createdAt(), listing.updatedAt(), listing.rowVersion(),
                listing.revisions().stream().mapToInt(ListingRevision::revisionNo).max().orElse(0),
                listing.revisions().stream()
                        .filter(revision -> revision.status() == RevisionStatus.APPROVED
                                || revision.status() == RevisionStatus.LIVE
                                || targetRevisionNoOrNull != null && revision.revisionNo() == targetRevisionNoOrNull)
                        .toList()));
    }

    /** The open records {@link #putOpenStops} or the updates left; none by default (E06S8-P7). */
    @Override
    public OpenStops findOpenStops(String listingId) {
        calls.add("findOpenStops " + listingId);
        return openStops(listingId);
    }

    /** A listing's open records, as if earlier stop commands had left them; nothing is recorded. */
    public void putOpenStops(String listingId, OpenStops stops) {
        openStops.put(listingId, stops);
    }

    /** The open records as the next read would find them. */
    public OpenStops openStops(String listingId) {
        return openStops.getOrDefault(listingId, OpenStops.NONE);
    }

    /** The stop changes {@link #update} applied, in order. */
    public List<StopChange> stopWrites() {
        return List.copyOf(stopWrites);
    }

    /**
     * The pending stop change applied as the adapter writes it (E06S8-D4): an insert beside an open record of the same
     * kind is what the open-record index refuses, and a close of a record that is not the open one is what the guarded
     * close refuses; both answer a concurrent change.
     */
    private OpenStops afterStopChange(Listing listing) {
        OpenStops current = openStops(listing.id());
        Optional<StopChange> pending = listing.pendingStopChange();
        if (pending.isEmpty()) {
            return current;
        }
        return switch (pending.get()) {
            case StopChange.PauseOpened opened -> {
                if (current.pauseOrNull() != null) {
                    throw new ListingChangedException();
                }
                yield new OpenStops(opened.pause(), current.takedownOrNull());
            }
            case StopChange.PauseClosed closed -> {
                if (current.pauseOrNull() == null || !current.pauseOrNull().id().equals(closed.pause().id())) {
                    throw new ListingChangedException();
                }
                yield new OpenStops(null, current.takedownOrNull());
            }
            case StopChange.TakedownOpened opened -> {
                if (current.takedownOrNull() != null) {
                    throw new ListingChangedException();
                }
                yield new OpenStops(current.pauseOrNull(), opened.takedown());
            }
            case StopChange.TakedownClosed closed -> {
                if (current.takedownOrNull() == null
                        || !current.takedownOrNull().id().equals(closed.takedown().id())) {
                    throw new ListingChangedException();
                }
                yield new OpenStops(current.pauseOrNull(), null);
            }
            case StopChange.Archived archived -> current;
        };
    }

    /**
     * Checks the two version invariants and the row version as the adapter does, then stores the listing with its state
     * and revisions, the summary and the record, and the record's entry then the listing's pending history.
     */
    @Override
    public void recordFreshnessWithPutLive(Listing listing, long loadedRowVersion, Instant now, FreshnessSummary next,
                                           FreshnessRecord record, ListingHistoryEntry entry) {
        calls.add("recordFreshnessWithPutLive " + listing.id());
        if (listing.rowVersion() != loadedRowVersion || record.listingRowVersion() != loadedRowVersion + 1) {
            throw new IllegalStateException("a record that puts live is written on the version its listing was loaded with");
        }
        Listing current = stored(listing.id()).orElseThrow(ListingChangedException::new);
        if (current.rowVersion() != loadedRowVersion) {
            throw new ListingChangedException();
        }
        store(current, listing, now);
        writePublication(listing);
        summaries.put(listing.id(), next);
        latestRecords.put(listing.id(), record);
        writtenRecords.add(record);
        writtenHistory.add(entry);
        writtenHistory.addAll(listing.pendingHistory());
    }

    private void store(Listing current, Listing listing, Instant updatedAt) {
        Map<Integer, ListingRevision> byNumber = new TreeMap<>();
        current.revisions().forEach(revision -> byNumber.put(revision.revisionNo(), revision));
        listing.pendingRevisionChanges().forEach(change ->
                byNumber.put(change.revision().revisionNo(), change.revision()));
        long open = byNumber.values().stream().filter(revision -> revision.status() == RevisionStatus.DRAFT
                || revision.status() == RevisionStatus.PENDING_REVIEW).count();
        long live = byNumber.values().stream().filter(revision -> revision.status() == RevisionStatus.LIVE).count();
        if (open > 1 || live > 1) {
            throw new ListingChangedException();
        }
        Listing next = Listing.load(current.id(), current.code(), current.unitId(), current.transactionType(),
                current.agreementId(), listing.state(), current.createdBy(), current.createdAt(), updatedAt,
                current.rowVersion() + 1, List.copyOf(byNumber.values()));
        stored.replaceAll(candidate -> candidate.id().equals(listing.id()) ? next : candidate);
    }

    /** The history rows the updates wrote, in order. */
    public List<ListingHistoryEntry> writtenHistory() {
        return List.copyOf(writtenHistory);
    }

    /** The stored listing, as the next read would find it. */
    public Optional<Listing> stored(String listingId) {
        return stored.stream().filter(listing -> listing.id().equals(listingId)).findFirst();
    }

    /** Another command committed first: the stored row version moves. */
    public void moveVersion(String listingId) {
        Listing current = stored(listingId).orElseThrow();
        Listing moved = Listing.load(current.id(), current.code(), current.unitId(), current.transactionType(),
                current.agreementId(), current.state(), current.createdBy(), current.createdAt(), current.updatedAt(),
                current.rowVersion() + 1, current.revisions());
        stored.replaceAll(candidate -> candidate.id().equals(listingId) ? moved : candidate);
    }

    /** A listing's stored summary and latest record, as if earlier records had made them; nothing is recorded. */
    public void putFreshness(String listingId, FreshnessSummary summary, FreshnessRecord latestOrNull) {
        summaries.put(listingId, summary);
        if (latestOrNull == null) {
            latestRecords.remove(listingId);
        } else {
            latestRecords.put(listingId, latestOrNull);
        }
    }

    /** A row the candidate query reads; the candidates are these rows only, whatever is stored. */
    public void putCandidate(ReconfirmationCandidate candidate) {
        candidates.add(candidate);
    }

    /** The records {@link #recordFreshness} wrote for the listing, in order. */
    public List<FreshnessRecord> freshnessRecords(String listingId) {
        return writtenRecords.stream().filter(record -> record.listingId().equals(listingId)).toList();
    }

    @Override
    public FreshnessSummary findFreshnessSummary(String listingId) {
        calls.add("findFreshnessSummary " + listingId);
        return summaries.getOrDefault(listingId, FreshnessSummary.none());
    }

    @Override
    public Optional<FreshnessRecord> findLatestFreshnessRecord(String listingId) {
        calls.add("findLatestFreshnessRecord " + listingId);
        return Optional.ofNullable(latestRecords.get(listingId));
    }

    /**
     * Enforces the row version as {@link #update} does, then stores the listing with the version plus one and the time,
     * keeps the next summary and the record as the latest, and adds the history entry.
     */
    @Override
    public void recordFreshness(String listingId, long loadedRowVersion, Instant now, FreshnessSummary next,
                                FreshnessRecord record, ListingHistoryEntry entry) {
        calls.add("recordFreshness " + listingId);
        Listing current = stored(listingId).orElseThrow(ListingChangedException::new);
        if (current.rowVersion() != loadedRowVersion) {
            throw new ListingChangedException();
        }
        Listing moved = Listing.load(current.id(), current.code(), current.unitId(), current.transactionType(),
                current.agreementId(), current.state(), current.createdBy(), current.createdAt(), now,
                current.rowVersion() + 1, current.revisions());
        stored.replaceAll(candidate -> candidate.id().equals(listingId) ? moved : candidate);
        summaries.put(listingId, next);
        latestRecords.put(listingId, record);
        writtenRecords.add(record);
        writtenHistory.add(entry);
    }

    /** The rows of {@link #putCandidate} with the SQL's filter, order, cursor and limit. */
    @Override
    public List<ReconfirmationCandidate> findReconfirmationCandidates(LocalDate confirmedOnOrBefore,
                                                                      ReconfirmationCandidate afterOrNull, int limit) {
        calls.add("findReconfirmationCandidates " + confirmedOnOrBefore + " " + limit);
        Comparator<ReconfirmationCandidate> keyOrder = Comparator
                .comparing((ReconfirmationCandidate candidate) -> candidate.summary().confirmedOnOrNull())
                .thenComparing(ReconfirmationCandidate::listingId);
        return candidates.stream()
                .filter(candidate -> candidate.storedState() != ListingState.ARCHIVED)
                .filter(candidate -> candidate.summary().confirmedOnOrNull() != null
                        && !candidate.summary().confirmedOnOrNull().isAfter(confirmedOnOrBefore))
                .filter(candidate -> afterOrNull == null || keyOrder.compare(candidate, afterOrNull) > 0)
                .sorted(keyOrder)
                .limit(limit)
                .toList();
    }

    /** The authors of a revision, as the recursive statement would answer them; nobody by default. */
    public void putAuthors(String revisionId, Set<String> authorIds) {
        authors.put(revisionId, Set.copyOf(authorIds));
    }

    /** A row the review candidate query reads; the candidates are these rows only, whatever is stored. */
    public void putReviewCandidate(ReviewCandidate candidate) {
        reviewCandidates.add(candidate);
    }

    /** The decisions {@link #update} stored, in order. */
    public List<RevisionDecision> decisions() {
        return List.copyOf(writtenDecisions);
    }

    /**
     * The working set of a decision as the adapter loads it: the target, the approved and the live revisions, and the
     * greatest number.
     */
    @Override
    public Optional<Listing> findForReview(String listingId, int revisionNo) {
        calls.add("findForReview " + listingId + " " + revisionNo);
        return stored(listingId).map(listing -> Listing.loadForCommand(listing.id(), listing.code(), listing.unitId(),
                listing.transactionType(), listing.agreementId(), listing.state(), listing.createdBy(),
                listing.createdAt(), listing.updatedAt(), listing.rowVersion(),
                listing.revisions().stream().mapToInt(ListingRevision::revisionNo).max().orElse(0),
                listing.revisions().stream()
                        .filter(revision -> revision.status() == RevisionStatus.APPROVED
                                || revision.status() == RevisionStatus.LIVE
                                || revision.revisionNo() == revisionNo)
                        .toList()));
    }

    /** The authors of {@link #putAuthors} for the ids asked, one call recorded; none for an empty set. */
    @Override
    public Map<String, Set<String>> findAuthors(Collection<String> revisionIds) {
        if (revisionIds.isEmpty()) {
            return Map.of();
        }
        calls.add("findAuthors " + revisionIds);
        Map<String, Set<String>> answer = new HashMap<>();
        revisionIds.forEach(id -> answer.put(id, authors.getOrDefault(id, Set.of())));
        return answer;
    }

    /** The rows of {@link #putReviewCandidate} in (submission time, revision id) order, after the cursor, limited. */
    @Override
    public List<ReviewCandidate> findReviewCandidates(Instant afterSubmittedAtOrNull, String afterRevisionIdOrNull,
                                                      int limit) {
        calls.add("findReviewCandidates " + afterSubmittedAtOrNull + " " + afterRevisionIdOrNull + " " + limit);
        Comparator<ReviewCandidate> keyOrder = Comparator.comparing(ReviewCandidate::submittedAt)
                .thenComparing(ReviewCandidate::revisionId);
        return reviewCandidates.stream()
                .filter(candidate -> afterSubmittedAtOrNull == null || keyOrder.compare(candidate,
                        new ReviewCandidate(null, null, null, afterRevisionIdOrNull, 1, afterSubmittedAtOrNull, null,
                                null)) > 0)
                .sorted(keyOrder)
                .limit(limit)
                .toList();
    }

    /** The decision {@link #update} stored for the listing's revision of that number. */
    @Override
    public Optional<RevisionDecision> findDecision(String listingId, int revisionNo) {
        calls.add("findDecision " + listingId + " " + revisionNo);
        Optional<String> revisionId = stored(listingId).flatMap(listing -> listing.revision(revisionNo))
                .map(ListingRevision::id);
        return revisionId.flatMap(id -> writtenDecisions.stream()
                .filter(decision -> decision.revisionId().equals(id))
                .findFirst());
    }

    /** Stores a publication row as if an earlier put live had written it. */
    public void putPublication(ListingPublication publication) {
        publications.put(publication.listingId(), publication);
    }

    /** The publication rows the put lives left, by listing id. */
    public Map<String, ListingPublication> publications() {
        return Map.copyOf(publications);
    }

    @Override
    public Optional<ListingPublication> findPublication(String code) {
        calls.add("findPublication " + code);
        return publications.values().stream().filter(publication -> publication.code().equals(code)).findFirst();
    }

    @Override
    public List<String> findPublishedListingIds(String unitId) {
        calls.add("findPublishedListingIds " + unitId);
        return publications.values().stream()
                .filter(publication -> publication.unitId().equals(unitId))
                .map(ListingPublication::listingId)
                .sorted()
                .toList();
    }

    /** The listing job's page (E06S7c-D2): the publication rows' listing ids, sorted, after the cursor, limited. */
    @Override
    public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
        calls.add("findPublishedListingIdsAfter " + afterListingIdOrNull + " " + limit);
        return publications.keySet().stream()
                .filter(id -> afterListingIdOrNull == null || id.compareTo(afterListingIdOrNull) > 0)
                .sorted()
                .limit(limit)
                .toList();
    }

    /**
     * The candidates in the order of the ids given (E06S7c-D3): a stored listing with a publication row, its row as
     * {@link #findRow} builds it, the publication's terms, the summary {@link #findFreshnessSummary} answers and the
     * stored fingerprint. Every call is recorded, an empty one too.
     */
    @Override
    public List<PublicationCandidate> findPublicationCandidates(Collection<String> listingIds) {
        calls.add("findPublicationCandidates " + List.copyOf(listingIds));
        List<PublicationCandidate> answer = new ArrayList<>();
        for (String listingId : listingIds) {
            ListingPublication publication = publications.get(listingId);
            Optional<Listing> listing = stored(listingId);
            if (publication != null && listing.isPresent()) {
                answer.add(new PublicationCandidate(toRow(listing.get()), publication.terms(),
                        summaries.getOrDefault(listingId, FreshnessSummary.none()), fingerprints.get(listingId)));
            }
        }
        return answer;
    }

    /**
     * The public list's chunk (E07S13-D8, E07S8-D9, E07S9-D1), filtered and ordered as the adapter's SQL: a stored listing
     * with a publication row, stored Published, whose summary {@link #findFreshnessSummary} answers is valid and confirmed
     * on or after the date, in the criteria's province and wards when set (a publication without a place matches no place
     * filter) and between its rents when set, in the criteria's order, after the cursor. Every call is recorded and
     * counted.
     */
    @Override
    public List<PublicListCandidate> findPublicListCandidates(LocalDate confirmedOnOrAfter, PublicListCriteria criteria,
                                                              PublicListCursor afterOrNull, int limit) {
        calls.add("findPublicListCandidates " + confirmedOnOrAfter + " " + criteria + " " + afterOrNull + " " + limit);
        publicListCandidateReads++;
        List<PublicListCandidate> passing = new ArrayList<>();
        for (ListingPublication publication : publications.values()) {
            Optional<Listing> listing = stored(publication.listingId());
            FreshnessSummary summary = summaries.getOrDefault(publication.listingId(), FreshnessSummary.none());
            if (!passesPrefilter(listing, summary, confirmedOnOrAfter) || !inPlaceOf(publication, criteria)
                    || !inRentsOf(publication, criteria)) {
                continue;
            }
            ListingRow row = toRow(listing.get());
            passing.add(new PublicListCandidate(row, publication.terms(), summary, row.code().value(),
                    publication.wentLiveAt()));
        }
        Comparator<PublicListCandidate> order = orderOf(criteria.order());
        return passing.stream()
                .filter(candidate -> afterOrNull == null || comesAfter(candidate, afterOrNull, criteria.order()))
                .sorted(order)
                .limit(limit)
                .toList();
    }

    /** The public list's prefilter on a listing with a publication row: stored Published, validly confirmed since then. */
    private static boolean passesPrefilter(Optional<Listing> listing, FreshnessSummary summary,
                                           LocalDate confirmedOnOrAfter) {
        return listing.isPresent() && listing.get().state() == ListingState.PUBLISHED
                && Boolean.TRUE.equals(summary.latestValidOrNull()) && summary.confirmedOnOrNull() != null
                && !summary.confirmedOnOrNull().isBefore(confirmedOnOrAfter);
    }

    /** The feed's chunk (E07S4-D8), filtered as the public list's and ordered by code, after the code when given. */
    @Override
    public List<SitemapCandidate> findSitemapCandidates(LocalDate confirmedOnOrAfter, String afterCodeOrNull,
                                                        int limit) {
        calls.add("findSitemapCandidates " + confirmedOnOrAfter + " " + afterCodeOrNull + " " + limit);
        List<SitemapCandidate> passing = new ArrayList<>();
        for (ListingPublication publication : publications.values()) {
            Optional<Listing> listing = stored(publication.listingId());
            FreshnessSummary summary = summaries.getOrDefault(publication.listingId(), FreshnessSummary.none());
            if (passesPrefilter(listing, summary, confirmedOnOrAfter)
                    && (afterCodeOrNull == null || publication.code().compareTo(afterCodeOrNull) > 0)) {
                passing.add(new SitemapCandidate(toRow(listing.get()), publication.terms(), summary,
                        publication.code(), publication.propertyTypeOrNull(), publication.bedrooms(),
                        publication.provinceCodeOrNull(), publication.wardCodeOrNull(), publication.wentLiveAt(),
                        publicChangedAts.get(publication.listingId())));
            }
        }
        return passing.stream().sorted(Comparator.comparing(SitemapCandidate::code)).limit(limit).toList();
    }

    /** The stored time of a publication's last public change; a publication put here has none until it is given one. */
    public void putPublicChangedAt(String listingId, Instant at) {
        publicChangedAts.put(listingId, at);
    }

    /**
     * True when the publication is in the criteria's province and one of its wards, each only when set (E07S8-D9); a
     * publication without a ward is in none.
     */
    private static boolean inPlaceOf(ListingPublication publication, PublicListCriteria criteria) {
        return (criteria.provinceCodeOrNull() == null
                || criteria.provinceCodeOrNull().equals(publication.provinceCodeOrNull()))
                && (criteria.wardCodes().isEmpty() || (publication.wardCodeOrNull() != null
                && criteria.wardCodes().contains(publication.wardCodeOrNull())));
    }

    /** True when the published monthly rent is between the criteria's bounds, each only when set (E07S9-D1). */
    private static boolean inRentsOf(ListingPublication publication, PublicListCriteria criteria) {
        long rent = publication.terms().monthlyRent();
        return (criteria.rentFromOrNull() == null || rent >= criteria.rentFromOrNull())
                && (criteria.rentToOrNull() == null || rent <= criteria.rentToOrNull());
    }

    /** The order of the list (listing-search BR-4): the rent first for the two rent orders, then the default order. */
    private static Comparator<PublicListCandidate> orderOf(PublicListOrder order) {
        Comparator<PublicListCandidate> byRent = Comparator.comparingLong(InMemoryListingRepository::rentOf);
        return switch (order) {
            case LATEST_CONFIRMED -> PUBLIC_LIST_ORDER;
            case RENT_ASC -> byRent.thenComparing(PUBLIC_LIST_ORDER);
            case RENT_DESC -> byRent.reversed().thenComparing(PUBLIC_LIST_ORDER);
        };
    }

    private static long rentOf(PublicListCandidate candidate) {
        return candidate.publishedTerms().monthlyRent();
    }

    /** How many times {@link #findPublicListCandidates} was called. */
    public int publicListCandidateReads() {
        return publicListCandidateReads;
    }

    /**
     * True when the candidate comes after the cursor in the list's order (the adapter's keyset condition): for a rent
     * order a higher (ascending) or lower (descending) rent, or the same rent and after it in the default order.
     */
    private static boolean comesAfter(PublicListCandidate candidate, PublicListCursor cursor, PublicListOrder order) {
        int byRent = Long.compare(rentOf(candidate), cursor.monthlyRent());
        if (order != PublicListOrder.LATEST_CONFIRMED && byRent != 0) {
            return order == PublicListOrder.RENT_ASC ? byRent > 0 : byRent < 0;
        }
        int byDate = cursor.confirmedOn().compareTo(candidate.freshness().confirmedOnOrNull());
        if (byDate != 0) {
            return byDate > 0;
        }
        int byLive = cursor.wentLiveAt().compareTo(candidate.wentLiveAt());
        if (byLive != 0) {
            return byLive > 0;
        }
        return candidate.code().compareTo(cursor.code()) > 0;
    }

    /** The publication rows of those codes (E07S13-D10), in any order; a code no row holds is left out. */
    @Override
    public List<ListingPublication> findPublications(Collection<String> codes) {
        calls.add("findPublications " + codes.stream().sorted().toList());
        return publications.values().stream().filter(publication -> codes.contains(publication.code())).toList();
    }

    /** The guarded write (E06S7c-D4): stored only when the stored value equals the one read, unless writes are lost. */
    @Override
    public boolean saveFingerprint(String listingId, PublicFingerprint readOrNull, PublicFingerprint next,
                                   Instant evaluatedAt) {
        calls.add("saveFingerprint " + listingId + " " + readOrNull + " " + next);
        if (loseFingerprintWrites || !Objects.equals(fingerprints.get(listingId), readOrNull)) {
            return false;
        }
        fingerprints.put(listingId, next);
        return true;
    }

    /** The call and its time are recorded (E07S4-D7); the forward-only column itself is the adapter's. */
    @Override
    public void markPublicChanged(String listingId, Instant at) {
        calls.add("markPublicChanged " + listingId);
        markedTimes.add(at);
    }

    /** The time of every {@link #markPublicChanged} call, in call order. */
    public List<Instant> markedTimes() {
        return List.copyOf(markedTimes);
    }

    @Override
    public void deleteFingerprints(Collection<String> listingIds) {
        calls.add("deleteFingerprints " + List.copyOf(listingIds));
        listingIds.forEach(fingerprints::remove);
    }

    /** Taken when free or its end is not after {@code now} (E06S7c-D2); the call is named without its token. */
    @Override
    public boolean claimEvaluationLease(String token, Instant now, Instant until) {
        calls.add("claimEvaluationLease");
        claims.add(Map.entry(token, until));
        if (leaseToken != null && leaseUntil.isAfter(now)) {
            return false;
        }
        leaseToken = token;
        leaseUntil = until;
        return true;
    }

    /** Released only by its own token: its end set to {@code now}. */
    @Override
    public void releaseEvaluationLease(String token, Instant now) {
        calls.add("releaseEvaluationLease");
        if (token.equals(leaseToken)) {
            leaseUntil = now;
        }
    }

    /** From now on every fingerprint write answers false and stores nothing (LJ-23). */
    public void loseFingerprintWrites() {
        loseFingerprintWrites = true;
    }

    /** A fingerprint stored as if an earlier run had written it; nothing is recorded. */
    public void putFingerprint(String listingId, PublicFingerprint fingerprint) {
        fingerprints.put(listingId, fingerprint);
    }

    /** The stored fingerprints, by listing id. */
    public Map<String, PublicFingerprint> fingerprints() {
        return Map.copyOf(fingerprints);
    }

    /** Another run holds the lease until the time given. */
    public void holdLease(String token, Instant until) {
        leaseToken = token;
        leaseUntil = until;
    }

    /** The lease's end, or null before any claim. */
    public Instant leaseUntil() {
        return leaseUntil;
    }

    /** The token and end of every claim call, in call order. */
    public List<Map.Entry<String, Instant>> claims() {
        return List.copyOf(claims);
    }

    /** E06S7-D3, as the adapter writes it: when a write is due, the row deleted, then the pending one stored. */
    private void writePublication(Listing listing) {
        if (listing.publicationWriteDue()) {
            publications.remove(listing.id());
            listing.pendingPublication().ifPresent(publication -> publications.put(listing.id(), publication));
        }
    }

    private static ListingRow toRow(Listing listing) {
        return new ListingRow(listing.id(), listing.code(), listing.unitId(), listing.transactionType(),
                listing.agreementId(), listing.state(), listing.createdBy(), listing.createdAt(), listing.rowVersion());
    }
}
