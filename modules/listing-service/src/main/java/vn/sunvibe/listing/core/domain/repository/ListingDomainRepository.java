package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.ListingCodeTakenException;
import vn.sunvibe.listing.core.domain.exception.OpenListingExistsException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Repository Interface - listings (listing-publish E06-S1 spec 5.1). The reads never load every revision of a listing
 * (E06S1-D17): each bounded read takes {@code limit + 1} rows newest first and answers {@code limit} with a flag.
 */
public interface ListingDomainRepository {

    /**
     * Inserts a new listing with its revisions and pending history, and flushes, so the two unique indexes refuse here.
     *
     * @throws OpenListingExistsException the agreement already has a listing not stored as archived (listing BR-1)
     * @throws ListingCodeTakenException  another listing holds the code (listing-detail BR-15)
     */
    void insert(Listing listing);

    /** The listing's own row. */
    Optional<ListingRow> findRow(String listingId);

    /** The {@code limit} newest revisions of the listing, by number descending. */
    ListingRevisionPage findNewestRevisions(String listingId, int limit);

    /** The {@code limit} newest listings of the agreement, by creation time then id, descending. */
    ListingRowPage findNewestByAgreement(String agreementId, int limit);

    /** Whether the agreement has a listing whose stored state is not {@code ARCHIVED}. */
    boolean hasOpen(String agreementId);

    /** Whether a listing holds this code. */
    boolean existsByCode(String code);

    /**
     * The listing loaded for a revision command (listing-publish E06-S2 spec E06S2-D19): its row, its open revision and
     * the target revision in their full form with their fees, and its greatest revision number, in four statements in
     * that order (plan E06S2-P16). Empty for an unknown listing; a target the listing lacks is not in the set.
     */
    Optional<Listing> findForCommand(String listingId, Integer targetRevisionNoOrNull);

    /** One revision of the listing in its full form, with its fees; two statements (E06S2-D14). */
    Optional<ListingRevision> findRevision(String listingId, int revisionNo);

    /**
     * The unit snapshot of the listing's Live revision, in whatever state the listing is now; empty when none is Live or
     * no listing has the id. One statement (listing-detail E07-S4 spec E07S4-D3).
     */
    Optional<UnitSnapshot> findLiveUnitSnapshot(String listingId);

    /** The number of the listing's Draft or Pending review revision, if it has one; one statement (E06S2-D20). */
    Optional<Integer> findOpenRevisionNo(String listingId);

    /**
     * Writes a revision command (listing-publish E06-S2 spec E06S2-D19): the listing row's guarded version update
     * first, with the stored state when the command changed it (E06-S6 spec E06S6-D6), then only the revision rows the
     * commands changed in their order (fee rows replaced only with the terms, written with a copy), then the pending
     * decisions (E06-S4 spec E06S4-D8), then the pending handlings of takedown marks (E06-S9 spec E06S9-D11), then the
     * pending stop record change (E06-S8 spec E06S8-D4: an insert, or a guarded close of the open record; E06S9-D4: the
     * archive record, with the listing's stored public fingerprint deleted), then the pending history; no entity stays
     * managed.
     *
     * @throws ListingChangedException another command moved the row version since the load, or a revision index, the
     *                                 decision's key, an open stop record index, the archive's or a handling's primary
     *                                 key refused a row as the backstop, or the stop record to close was no longer open
     */
    void update(Listing listing);

    /**
     * The listing row locked {@code FOR UPDATE} until the transaction ends (listing-publish E06-S6 spec E06S6-D5 step
     * (8)): its row version as locked; empty for an unknown listing. One statement. A command whose answer depends on the
     * lead's assignee asks E05 for the standing only after it (E06-S13 spec 5.7): a submission, a decision and every photo
     * command. The agreement's row is always locked after this one.
     */
    Optional<Long> lockRow(String listingId);

    /** The number of the listing's Approved revision still waiting, if any (E06-S6 spec E06S6-D7); one statement. */
    Optional<Integer> findApprovedRevisionNo(String listingId);

    /**
     * The listing loaded for a put live (listing-publish E06-S6 spec E06S6-D5 step (6)): its row, the target revision when
     * one is named, the Approved revision still waiting and the live revision, each in its full form with its fees, and
     * its greatest revision number, unlocked, in the four statements of {@link #findForCommand}. Empty for an unknown
     * listing; a target the listing lacks is not in the set.
     */
    Optional<Listing> findForPutLive(String listingId, Integer targetRevisionNoOrNull);

    /**
     * The open stop records of a listing (listing-publish E06-S8 spec E06S8-D4, D5 step (4)): its open pause and its open
     * takedown, each possibly none, in one statement over the two tables, unlocked. A stop command reads them first,
     * before the row and the working set: every writer of the two tables moves the listing's row version, so when the row
     * and the working set read after them both hold the caller's version, the records belong to that version.
     */
    OpenStops findOpenStops(String listingId);

    /**
     * Writes a valid freshness record that put the approved revision live (listing-publish E06-S6 spec E06S6-D6, D7):
     * checks that the listing was loaded on {@code loadedRowVersion} and that the record stores the next version; then
     * the listing row's guarded update of {@link #recordFreshness} with the listing's state, then the listing's revision
     * rows, then the record, its history row and the listing's pending history; one flush, no entity stays managed.
     *
     * @throws IllegalStateException   the caller broke one of the two version invariants; nothing is written
     * @throws ListingChangedException another command moved the row version since {@code loadedRowVersion} was read
     */
    void recordFreshnessWithPutLive(Listing listing, long loadedRowVersion, Instant now, FreshnessSummary next,
                                    FreshnessRecord record, ListingHistoryEntry entry);

    /**
     * The listing's freshness summary, from its row (listing-publish E06-S3 spec E06S3-D6); {@link FreshnessSummary#none()}
     * for a listing with no record. One statement.
     */
    FreshnessSummary findFreshnessSummary(String listingId);

    /** The listing's latest freshness record: the greatest listing row version. One statement. */
    Optional<FreshnessRecord> findLatestFreshnessRecord(String listingId);

    /**
     * Writes a freshness record (listing-publish E06-S3 spec E06S3-D6): the listing row's guarded update first, which
     * moves the row version, {@code updated_at} and the two summary columns together; then the record and its history
     * row, two inserts and one flush; no entity stays managed. A violation of the record's unique row version is not
     * translated: only a broken guard can produce one (plan E06S3-P14). A valid record that puts the approved revision
     * live is written by {@link #recordFreshnessWithPutLive} instead (E06-S6 spec E06S6-D6).
     *
     * @throws ListingChangedException another command moved the row version since {@code loadedRowVersion} was read
     */
    void recordFreshness(String listingId, long loadedRowVersion, Instant now, FreshnessSummary next,
                         FreshnessRecord record, ListingHistoryEntry entry);

    /**
     * At most {@code limit} listings not stored as archived whose latest valid confirmation is on or before the date, in
     * (confirmation date, id) order, after the cursor when one is given (listing-publish E06-S3 spec E06S3-D7). One
     * statement.
     */
    List<ReconfirmationCandidate> findReconfirmationCandidates(LocalDate confirmedOnOrBefore,
                                                               ReconfirmationCandidate afterOrNull, int limit);

    /**
     * The listing loaded for a review decision (listing-publish E06-S4 plan E06S4-P2): its row, the target, the approved
     * revision still waiting and the live revision (E06-S6 spec E06S6-D7), each in its full form with its fees, and its
     * greatest revision number, read as {@link #findForCommand} reads them. Empty for an unknown listing; a target the
     * listing lacks is not in the set.
     */
    Optional<Listing> findForReview(String listingId, int revisionNo);

    /**
     * The authors of each revision (listing-publish E06-S4 spec E06S4-D3, plan E06S4-P4): its creator, the actors of its
     * authoring history rows ({@code CREATED}, {@code REVISION_STARTED}, {@code REVISION_SAVED}, {@code TERMS_CAPTURED},
     * {@code REVISION_SUBMITTED}, {@code REVISION_COPIED}, {@code PHOTO_ADDED}, {@code PHOTO_REMOVED},
     * {@code PHOTOS_ARRANGED}), and the authors of any revision it was copied from, followed back through every copy. One
     * statement for the set; none for an empty set. A revision unknown here is left out.
     */
    Map<String, Set<String>> findAuthors(Collection<String> revisionIds);

    /**
     * At most {@code limit} Pending review revisions of listings not stored as archived, in (submission time, revision id)
     * order, after the cursor when both parts are given (listing-publish E06-S4 spec E06S4-D10, plan E06S4-P5). One
     * statement.
     */
    List<ReviewCandidate> findReviewCandidates(Instant afterSubmittedAtOrNull, String afterRevisionIdOrNull, int limit);

    /** The stored decision of the listing's revision of that number (E06-S4 spec E06S4-D15); one statement. */
    Optional<RevisionDecision> findDecision(String listingId, int revisionNo);

    /**
     * The publication row of that code with its fee rows in fee number order (listing-publish E06-S7 spec E06S7-D5 step
     * (1)); empty for a code no row holds. Two statements. {@link #update} and {@link #recordFreshnessWithPutLive}
     * replace a listing's row with each put live, resume and reinstatement (E06S7-D3), its time of the last public change
     * then the time of that command (listing-detail E07-S4 spec E07S4-D7); nothing else writes its public data, except
     * that time alone by {@link #markPublicChanged}. That time is not part of the answer.
     */
    Optional<ListingPublication> findPublication(String code);

    /**
     * The ids of the listings of the unit that have a publication row, in id order (E06S7-D13). One statement, at most
     * the listings of one unit.
     */
    List<String> findPublishedListingIds(String unitId);

    /**
     * The listing job's page (listing-publish E06-S7c spec E06S7c-D2 step 2): at most {@code limit} ids of listings that
     * have a publication row, in id order, after the cursor when one is given. One statement on the publication table's
     * primary key. Its one caller is {@code ListingEvaluationService}.
     */
    List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit);

    /**
     * What the listing job evaluates of the listings given (E06S7c-D3): each one's row, its publication row's terms with
     * its fee rows in fee number order, its freshness summary and its stored fingerprint; a listing without a publication
     * row is left out; in listing id order. Two statements (the candidates, then the fees of all of them), none for an
     * empty set. Its one caller is {@code ListingEvaluationService}.
     */
    List<PublicationCandidate> findPublicationCandidates(Collection<String> listingIds);

    /**
     * The public list's chunk (listing-search E07-S13 spec E07S13-D8; E07-S8 spec 5.3, E07S8-D9): at most {@code limit}
     * listings with a publication row, stored Published, whose latest record is a valid confirmation on or after the
     * date, in the criteria's province and wards when set (a publication without a place matches no place filter), in
     * the criteria's order: confirmation date descending, put-live time descending, code ascending, after the monthly
     * rent ascending or descending for the two rent orders; after the cursor when one is given. Two statements (the rows,
     * then the fee rows of all of them in fee number order). Its one caller is {@code ListingPublicQueryService}.
     */
    List<PublicListCandidate> findPublicListCandidates(LocalDate confirmedOnOrAfter, PublicListCriteria criteria,
                                                       PublicListCursor afterOrNull, int limit);

    /**
     * One chunk of the sitemap feed's candidates (listing-detail E07-S4 spec E07S4-D8): the listings that pass the
     * prefilter of {@link #findPublicListCandidates} at that date, by code ascending, after the code when one is given
     * (it need not exist), at most {@code limit}, with their published fees in fee number order. Two statements, one when
     * no row came. Its one caller is {@code ListingSitemapQueryService}.
     */
    List<SitemapCandidate> findSitemapCandidates(LocalDate confirmedOnOrAfter, String afterCodeOrNull, int limit);

    /**
     * The publication rows of those codes with their fee rows in fee number order, in any order (E07S13-D10); a code no
     * row holds is left out. Two statements, none for no code.
     */
    List<ListingPublication> findPublications(Collection<String> codes);

    /**
     * The listing job's guarded fingerprint write (E06S7c-D4): an update guarded by the values read when a fingerprint
     * was read, else an insert that does nothing on a conflict. One statement; true when it wrote. Its one caller is
     * {@code ListingEvaluationService}.
     */
    boolean saveFingerprint(String listingId, PublicFingerprint readOrNull, PublicFingerprint next, Instant evaluatedAt);

    /**
     * Moves the time of the listing's last public change to {@code at} (listing-detail E07-S4 spec E07S4-D7), forward
     * only: an equal or an earlier time, and a listing without a publication row, change nothing and are no error; a row
     * without that time counts from its put-live time. One statement; it moves no row version. Its two callers are the
     * freshness record of {@code ListingCommandService} and {@code ListingEvaluationService}, which takes this row before
     * the fingerprint, as an archive does.
     */
    void markPublicChanged(String listingId, Instant at);

    /**
     * Deletes the stored fingerprints of the listings given, so the next run of the listing job signals each once more
     * (E06S7c-D6). One statement, none for an empty set. Its one caller is {@code ListingSignalService}.
     */
    void deleteFingerprints(Collection<String> listingIds);

    /**
     * Claims the listing job's lease (E06S7c-D2 step 1): an upsert of its one row that takes it when it is free or its end
     * is not after {@code now}, with the token and end given. One statement; true when this call took it. Its one caller
     * is {@code ListingEvaluationService}.
     */
    boolean claimEvaluationLease(String token, Instant now, Instant until);

    /**
     * Releases the listing job's lease (E06S7c-D2 step 4): its end set to {@code now} where the token is the one given; a
     * lease another run took over is left alone. One statement. Its one caller is {@code ListingEvaluationService}.
     */
    void releaseEvaluationLease(String token, Instant now);

    /**
     * A listing loaded for an archive (listing-publish E06-S9 spec E06S9-D5, D6): its working set is every Draft, Pending
     * review, Approved and Live revision (at most three, one open, one approved and one live), with their fees and the
     * greatest revision number, read as {@link #findForPutLive} reads its set; empty for an unknown listing.
     */
    Optional<Listing> findForArchive(String listingId);

    /** The stored archive record of the listing (E06S9-D4); empty when none was stored. One statement. */
    Optional<ArchiveRecord> findArchive(String listingId);

    /**
     * The listings of the unit not stored as archived, in id order (E06S9-D8: E05's consumer archives the ended ones). One
     * statement on {@code idx_listings_unit}, at most the listings of one unit.
     */
    List<ListingRow> findUnarchivedOfUnit(String unitId);

    /**
     * The listing job's archive pass page (E06S9-D9): at most {@code limit} listings not stored as archived, in id order,
     * after the cursor when one is given. One statement on {@code ix_listings_unarchived}.
     */
    List<ListingRow> findUnarchivedAfter(String afterListingIdOrNull, int limit);

    /**
     * The open takedown marks of a listing (listing-publish BR-12; E06S9-D10): the open takedowns that no handling row
     * covers, of the other listings of its unit and transaction type created before it (by created time, then id), in
     * (taken-down time, id) order, each with its listing's code. One statement; empty for an unknown listing. Unbounded on
     * purpose: their number is bounded by how they arise.
     */
    List<TakedownMark> findOpenTakedownMarks(String listingId);

    /** Which of the listings given hold at least one open takedown mark (E06S9-D12). One statement, none for no id. */
    Set<String> findMarkedListingIds(Collection<String> listingIds);

    /**
     * The other listings of the listing's unit and transaction type created before it, newest first by (created time, id),
     * at most {@code limit}, each with its stored archive record or none (E06S9-D12). One statement.
     */
    List<EarlierListing> findEarlierListings(String listingId, int limit);

    /**
     * The newest {@code perListing} takedowns of each listing given, by (taken-down time, id) descending, each with whether
     * a handling row covers it (E06S9-D12); a listing without one is left out. One statement, none for no id.
     */
    Map<String, List<TakedownEntry>> findTakedowns(Collection<String> listingIds, int perListing);

    /**
     * The listings whose open takedown no handling row covers, by listing id descending, at most {@code limit}, before the
     * cursor when one is given (E06S9-D12: the property's other units). One statement on {@code uq_listing_takedowns_open}.
     */
    List<ListingRow> findOpenTakedownListings(String beforeListingIdOrNull, int limit);

    /**
     * At most {@code limit} listings in listing id descending order, before the id when one is given, that meet every
     * condition of the criteria (listing-publish E06S16a-D4, D5), each with its freshness summary, its live revision's
     * terms (fees in fee number order) and whether a publication row exists. Two statements: the rows with their live
     * revision and publication flag, then the fee rows of those live revisions; bound parameters only.
     */
    List<ListingListCandidate> findListCandidates(ListingListCriteria criteria, String beforeListingIdOrNull, int limit);

    /**
     * The list candidate of the one listing whose code equals {@code code}, as {@link #findListCandidates} answers it, or
     * empty (listing-detail E07-S15b spec E07S15b-D7): the list's statement with one equality on the unique code index,
     * then the fee rows only when it has live terms; no lock, bound parameters only.
     */
    Optional<ListingListCandidate> findListCandidateByCode(String code);

    /**
     * At most {@code limit} history rows of the listing by (occurred time, id) descending, after that row of the listing
     * when an id is given (listing-publish E06S16a-D6); an id that is no row of the listing gives no row. One statement
     * on {@code idx_listing_history_listing}.
     */
    List<ListingHistoryEntry> findHistory(String listingId, String afterEntryIdOrNull, int limit);

    /**
     * What a submission and a Draft's read need of the revision's photos at {@code now} (listing-publish E06-S11 spec
     * 5.4, E06-S13 spec 5.1): how many are live and not taken out, by the rule of {@code ListingPhoto.isLive}, how many of
     * those are not READY, whether one of them is the cover, and the captions of those whose bytes arrived in (added
     * time, photo id) order; {@link DraftPhotos#NONE} without any. One statement.
     */
    DraftPhotos findDraftPhotos(String listingId, int revisionNo, Instant now);
}
