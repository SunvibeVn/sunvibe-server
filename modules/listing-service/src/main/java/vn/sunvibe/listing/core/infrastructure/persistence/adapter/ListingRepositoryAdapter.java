package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.ListingCodeTakenException;
import vn.sunvibe.listing.core.domain.exception.OpenListingExistsException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.ChargeUnit;
import vn.sunvibe.listing.core.domain.model.listing.DepositBasis;
import vn.sunvibe.listing.core.domain.model.listing.FeeBasis;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;
import vn.sunvibe.listing.core.domain.model.listing.RevisionChange;
import vn.sunvibe.listing.core.domain.model.listing.RevisionChangeKind;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.StopChange;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownHandling;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.model.listing.TermsSource;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.repository.EarlierListing;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.listing.core.domain.repository.ListingRevisionPage;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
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
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingFreshnessRecordEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingHistoryEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPublicationEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPublicationFeeEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionFeeEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionReviewEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingFreshnessRecordJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingHistoryJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPublicationFeeJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPublicationJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionFeeJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionReviewJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoCopySql;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Repository Implementation - listings, their revisions and history. No entity stays managed after a call. */
@Service
@RequiredArgsConstructor
public class ListingRepositoryAdapter implements ListingDomainRepository {

    /** listing BR-1, stored per agreement (listing-publish E06-S1 spec E06S1-D4): one listing not archived. */
    private static final String OPEN_LISTING_INDEX = "uq_listings_agreement_open";
    /** listing-detail BR-15: a code is unique among every code ever issued. */
    private static final String CODE_INDEX = "uq_listings_code";
    /** listing-publish BR-6: at most one Draft or Pending review revision per listing. */
    private static final String OPEN_REVISION_INDEX = "uq_listing_revisions_open";
    /** listing section 3.3: the revisions of a listing have distinct numbers. */
    private static final String REVISION_NUMBER_INDEX = "uq_listing_revisions_number";
    /** listing-publish BR-6, E06-S4 spec E06S4-D9: at most one Approved revision per listing. */
    private static final String APPROVED_REVISION_INDEX = "uq_listing_revisions_approved";
    /** listing-publish BR-6, E06-S6 spec E06S6-D6: at most one Live revision per listing. */
    private static final String LIVE_REVISION_INDEX = "uq_listing_revisions_live";
    /** listing-publish US-4 AC-3, E06-S4 spec E06S4-D8: one decision per revision. */
    private static final String DECISION_KEY = "listing_revision_reviews_pkey";
    private static final int MAX_CAUSE_DEPTH = 20;
    /**
     * E06S2-D19: the open revision and the target, or for a decision or a put live the target, the waiting approval and
     * the live revision: three rows at most.
     */
    private static final int WORKING_SET_LIMIT = 3;
    private static final List<RevisionStatus> OPEN_STATUSES = List.of(RevisionStatus.DRAFT,
            RevisionStatus.PENDING_REVIEW);
    /**
     * E06-S4 plan E06S4-P2, E06-S6 spec E06S6-D7: a decision's working set is its target, the approved revision still
     * waiting and the live revision.
     */
    private static final List<RevisionStatus> REVIEW_STATUSES = List.of(RevisionStatus.APPROVED, RevisionStatus.LIVE);
    /** E06-S6 spec E06S6-D5 step (6): a put live's working set is its target, the approved and the live revision. */
    private static final List<RevisionStatus> PUT_LIVE_STATUSES = List.of(RevisionStatus.APPROVED,
            RevisionStatus.LIVE);
    /**
     * E06S7-D3: the listing's publication row deleted, its fee and image rows by the cascade; the row version it held, if
     * any, and the image ids it showed (listing-publish E06-S14 spec 5.5), null for none. The inner read sees the
     * statement's snapshot, so the rows the cascade takes are still in it.
     */
    private static final String DELETE_PUBLICATION = "DELETE FROM listing_publications WHERE listing_id = ?1"
            + " RETURNING row_version, (SELECT string_agg(CAST(image_id AS text), ' ') FROM listing_publication_photos"
            + " WHERE listing_id = ?1)";
    /**
     * listing-detail E07-S4 spec E07S4-D7: the last public change moved forward only, an empty one counted from the put
     * live; no other column, the row version neither.
     */
    private static final String MARK_PUBLIC_CHANGED = "UPDATE listing_publications SET public_changed_at = :at"
            + " WHERE listing_id = :id AND COALESCE(public_changed_at, went_live_at) < :at";
    /** listing-publish E06-S7c spec E06S7c-D2 step 2: the listing job's first page, on the publication primary key. */
    private static final String FIRST_PAGE =
            "SELECT listing_id FROM listing_publications ORDER BY listing_id LIMIT :limit";
    /** E06S7c-D2 step 2: the page after the cursor. */
    private static final String NEXT_PAGE =
            "SELECT listing_id FROM listing_publications WHERE listing_id > :after ORDER BY listing_id LIMIT :limit";
    /**
     * E06S7c-D3: each listing's row, its published terms and its stored fingerprint, its KT-1 date (listing-detail
     * E07-S3 spec E07S3-D10) and its photo labels (listing-publish E06-S14 spec 5.6) included; no row without a
     * publication.
     */
    private static final String CANDIDATES = "SELECT l.id, l.code, l.unit_id, l.transaction_type, l.agreement_id,"
            + " l.state, l.created_by, l.created_at, l.row_version, l.freshness_confirmed_on, l.freshness_latest_valid,"
            + " p.monthly_rent, p.deposit_basis, p.deposit_months, p.deposit_amount, p.minimum_term_months,"
            + " p.payment_period_months, p.went_live_at, f.visible, f.listing_row_version, f.visited_on,"
            + " f.interior_photos, f.exterior_photos"
            + " FROM listing_publications p JOIN listings l ON l.id = p.listing_id"
            + " LEFT JOIN listing_public_fingerprints f ON f.listing_id = p.listing_id"
            + " WHERE p.listing_id IN (:ids) ORDER BY p.listing_id";
    /** E06S7c-D3: the fee rows of every candidate at once, in (listing, fee number) order. */
    private static final String CANDIDATE_FEES = "SELECT listing_id, fee_no, name, basis, amount, charge_unit"
            + " FROM listing_publication_fees WHERE listing_id IN (:ids) ORDER BY listing_id, fee_no";
    /**
     * listing-search E07-S13 spec E07S13-D8: the public list's candidates, the columns of {@link #CANDIDATES} without the
     * fingerprint.
     */
    private static final String PUBLIC_LIST_COLUMNS = "SELECT l.id, l.code, l.unit_id, l.transaction_type,"
            + " l.agreement_id, l.state, l.created_by, l.created_at, l.row_version, l.freshness_confirmed_on,"
            + " l.freshness_latest_valid, p.monthly_rent, p.deposit_basis, p.deposit_months, p.deposit_amount,"
            + " p.minimum_term_months, p.payment_period_months, p.went_live_at";
    /**
     * E07S13-D8: the SQL prefilter keeps listings with a publication row, stored Published, whose latest record is a
     * valid confirmation on or after the bound (conditions (a) and (e) of listing-publish BR-11, rechecked in Java).
     */
    private static final String PUBLIC_LIST_PREFILTER = " FROM listing_publications p JOIN listings l"
            + " ON l.id = p.listing_id"
            + " WHERE l.state = 'PUBLISHED' AND l.freshness_latest_valid AND l.freshness_confirmed_on >= :bound";
    /** E07S13-D8: the public list's candidates before its filters, cursor and order. */
    private static final String PUBLIC_LIST_SELECT = PUBLIC_LIST_COLUMNS + PUBLIC_LIST_PREFILTER;
    /**
     * listing-detail E07-S4 spec E07S4-D8: the sitemap feed's candidates: the list's columns and prefilter, with what an
     * address is built from and the time of the last public change.
     */
    private static final String SITEMAP_SELECT = PUBLIC_LIST_COLUMNS + ", p.property_type, p.bedrooms,"
            + " p.province_code, p.ward_code, p.public_changed_at" + PUBLIC_LIST_PREFILTER;
    /** E07S4-D8: only the listings after the code bound; no listing need have it. */
    private static final String SITEMAP_AFTER = " AND l.code > :after";
    /** E07S4-D8: by the unique code, then the limit. */
    private static final String SITEMAP_ORDER = " ORDER BY l.code ASC LIMIT :limit";
    /** listing-search E07-S8 spec 5.3 (E07S8-D9): only the publications of the province bound. */
    private static final String PUBLIC_LIST_PROVINCE = " AND p.province_code = :province";
    /** E07S8-D9: only the publications in one of the wards bound; a publication without a place matches none. */
    private static final String PUBLIC_LIST_WARDS = " AND p.ward_code IN (:wards)";
    /** listing-search E07-S9 spec 5.1 (E07S9-D1): only the publications whose monthly rent is at least the one bound. */
    private static final String PUBLIC_LIST_RENT_FROM = " AND p.monthly_rent >= :rentFrom";
    /** E07S9-D1: only the publications whose monthly rent is at most the one bound. */
    private static final String PUBLIC_LIST_RENT_TO = " AND p.monthly_rent <= :rentTo";
    /** E07S13-D8: after the cursor in the default order, by the full sort tuple and its directions (spec 5.3's T). */
    private static final String PUBLIC_LIST_AFTER_TUPLE = "(l.freshness_confirmed_on < :c"
            + " OR (l.freshness_confirmed_on = :c AND p.went_live_at < :w)"
            + " OR (l.freshness_confirmed_on = :c AND p.went_live_at = :w AND l.code > :code))";
    /** E07S13-D8: the chunk after the cursor of the default order. */
    private static final String PUBLIC_LIST_AFTER = " AND " + PUBLIC_LIST_AFTER_TUPLE;
    /** E07S8-D9: after the cursor of the rent ascending order: a higher rent, or the same rent and the tuple after. */
    private static final String PUBLIC_LIST_AFTER_RENT_ASC = " AND (p.monthly_rent > :r OR (p.monthly_rent = :r AND "
            + PUBLIC_LIST_AFTER_TUPLE + "))";
    /** E07S8-D9: after the cursor of the rent descending order: a lower rent, or the same rent and the tuple after. */
    private static final String PUBLIC_LIST_AFTER_RENT_DESC = " AND (p.monthly_rent < :r OR (p.monthly_rent = :r AND "
            + PUBLIC_LIST_AFTER_TUPLE + "))";
    /** E07S13-D8: the default order, total by the unique code, then the limit. */
    private static final String PUBLIC_LIST_DEFAULT_ORDER =
            "l.freshness_confirmed_on DESC, p.went_live_at DESC, l.code ASC LIMIT :limit";
    /** E07S13-D8: the list's default order (listing-search BR-4 order 1). */
    private static final String PUBLIC_LIST_ORDER = " ORDER BY " + PUBLIC_LIST_DEFAULT_ORDER;
    /** E07S8-D9: the monthly rent ascending, then the default order (listing-search BR-4 order 2). */
    private static final String PUBLIC_LIST_ORDER_RENT_ASC = " ORDER BY p.monthly_rent ASC, "
            + PUBLIC_LIST_DEFAULT_ORDER;
    /** E07S8-D9: the monthly rent descending, then the default order (listing-search BR-4 order 3). */
    private static final String PUBLIC_LIST_ORDER_RENT_DESC = " ORDER BY p.monthly_rent DESC, "
            + PUBLIC_LIST_DEFAULT_ORDER;
    /**
     * E06S7c-D4: a stored fingerprint was read; written only while the row still holds the values read, the KT-1 date
     * among them (E07S3-D10; a null date compared as a value) and the two photo labels (listing-publish E06-S14 spec 5.6).
     */
    private static final String UPDATE_FINGERPRINT = "UPDATE listing_public_fingerprints SET visible = :visible,"
            + " listing_row_version = :version, visited_on = CAST(:visitedOn AS DATE), interior_photos = :interior,"
            + " exterior_photos = :exterior, evaluated_at = :at"
            + " WHERE listing_id = :id AND visible = :readVisible AND listing_row_version = :readVersion"
            + " AND visited_on IS NOT DISTINCT FROM CAST(:readVisitedOn AS DATE)"
            + " AND interior_photos = :readInterior AND exterior_photos = :readExterior";
    /** E06S7c-D4: none was read; a row written meanwhile wins. */
    private static final String INSERT_FINGERPRINT = "INSERT INTO listing_public_fingerprints (listing_id, visible,"
            + " listing_row_version, visited_on, interior_photos, exterior_photos, evaluated_at) VALUES (:id, :visible,"
            + " :version, CAST(:visitedOn AS DATE), :interior, :exterior, :at) ON CONFLICT (listing_id) DO NOTHING";
    /** E06S7c-D6: the fingerprints of the listings E05's event signals. */
    private static final String DELETE_FINGERPRINTS = "DELETE FROM listing_public_fingerprints WHERE listing_id IN (:ids)";
    /**
     * E06S7c-D2 step 1: the lease taken when free or ended; PostgreSQL rechecks the WHERE of DO UPDATE on the row it locks
     * (persistence.md), so two claims never both take it.
     */
    private static final String CLAIM_LEASE = "INSERT INTO listing_evaluation_leases (name, lease_token, lease_until)"
            + " VALUES ('LISTING_EVALUATION', :token, :until) ON CONFLICT (name) DO UPDATE"
            + " SET lease_token = EXCLUDED.lease_token, lease_until = EXCLUDED.lease_until"
            + " WHERE listing_evaluation_leases.lease_until <= :now RETURNING lease_token";
    /** E06S7c-D2 step 4: released by its own token only. */
    private static final String RELEASE_LEASE = "UPDATE listing_evaluation_leases SET lease_until = :now"
            + " WHERE name = 'LISTING_EVALUATION' AND lease_token = :token";
    /** listing-publish E06-S8 spec E06S8-D4: at most one open pause per listing. */
    private static final String PAUSE_OPEN_INDEX = "uq_listing_pauses_open";
    /** E06S8-D4: at most one open takedown per listing. */
    private static final String TAKEDOWN_OPEN_INDEX = "uq_listing_takedowns_open";
    /** E06S8-D5 step (4): the open records of a listing, one statement over both tables, the command's first read. */
    private static final String FIND_OPEN_STOPS = "SELECT 'PAUSE' AS kind, p.id, p.reason_group, p.note,"
            + " p.paused_by AS actor, p.paused_at AS at, CAST(NULL AS VARCHAR(30)) AS state_before"
            + " FROM listing_pauses p WHERE p.listing_id = :listingId AND p.resumed_at IS NULL"
            + " UNION ALL SELECT 'TAKEDOWN', t.id, t.reason_group, t.note, t.taken_down_by, t.taken_down_at,"
            + " t.state_before FROM listing_takedowns t WHERE t.listing_id = :listingId AND t.reinstated_at IS NULL";
    /** E06S8-D4: a new open pause. */
    private static final String INSERT_PAUSE = "INSERT INTO listing_pauses (id, listing_id, reason_group, note,"
            + " paused_by, paused_at) VALUES (:id, :listingId, :reasonGroup, :note, :pausedBy, :pausedAt)";
    /** E06S8-D4: the open pause closed once, guarded by being open. */
    private static final String CLOSE_PAUSE = "UPDATE listing_pauses SET resumed_by = :by, resumed_at = :at"
            + " WHERE id = :id AND resumed_at IS NULL";
    /** E06S8-D4: a new open takedown with the state it left. */
    private static final String INSERT_TAKEDOWN = "INSERT INTO listing_takedowns (id, listing_id, reason_group, note,"
            + " taken_down_by, taken_down_at, state_before) VALUES (:id, :listingId, :reasonGroup, :note, :takenDownBy,"
            + " :takenDownAt, :stateBefore)";
    /** E06S8-D4: the open takedown closed once with its note, guarded by being open. */
    private static final String CLOSE_TAKEDOWN = "UPDATE listing_takedowns SET reinstated_by = :by,"
            + " reinstated_at = :at, reinstatement_note = :note WHERE id = :id AND reinstated_at IS NULL";

    /** listing-publish E06-S9 spec E06S9-D4: one archive record per listing. */
    private static final String ARCHIVE_KEY = "pk_listing_archives";
    /** E06S9-D11: one handling per takedown. */
    private static final String HANDLING_KEY = "pk_listing_takedown_handlings";
    /** E06S9-D5: an archive's working set is the open, the Approved and the Live revision. */
    private static final List<RevisionStatus> ARCHIVE_STATUSES = List.of(RevisionStatus.DRAFT,
            RevisionStatus.PENDING_REVIEW, RevisionStatus.APPROVED, RevisionStatus.LIVE);
    /** The columns of a {@link ListingRow} as {@link #rowOf} reads them, from the alias {@code l}. */
    private static final String ROW_COLUMNS = "l.id, l.code, l.unit_id, l.transaction_type, l.agreement_id, l.state,"
            + " l.created_by, l.created_at, l.row_version";
    /** E06S9-D4: the archive record, written once in the listing's guarded write. A null binds with its type. */
    private static final String INSERT_ARCHIVE = "INSERT INTO listing_archives (listing_id, reason_group, note,"
            + " archived_by, archived_at, state_before) VALUES (:listingId, :reasonGroup, CAST(:note AS VARCHAR),"
            + " CAST(:archivedBy AS VARCHAR), :archivedAt, :stateBefore)";
    /** E06S9-D5: the archived listing's stored public fingerprint, deleted with the archive. */
    private static final String DELETE_FINGERPRINT = "DELETE FROM listing_public_fingerprints WHERE listing_id = ?1";
    /** E06S9-D11: one handling of a takedown mark, written with the approval's decision. */
    private static final String INSERT_HANDLING = "INSERT INTO listing_takedown_handlings (takedown_id, listing_id,"
            + " revision_no, note, handled_by, handled_at) VALUES (:takedownId, :listingId, :revisionNo, :note,"
            + " :handledBy, :handledAt)";
    /** E06S9-D4: the stored archive record of a listing, on its primary key. */
    private static final String FIND_ARCHIVE = "SELECT reason_group, note, archived_by, archived_at, state_before"
            + " FROM listing_archives WHERE listing_id = :listingId";
    /** E06S9-D8: the unit's listings not stored as archived, in id order, on idx_listings_unit. */
    private static final String UNARCHIVED_OF_UNIT = "SELECT " + ROW_COLUMNS + " FROM listings l"
            + " WHERE l.unit_id = :unitId AND l.state <> 'ARCHIVED' ORDER BY l.id";
    /** E06S9-D9: the archive pass's first page, on ix_listings_unarchived. */
    private static final String UNARCHIVED_FIRST = "SELECT " + ROW_COLUMNS + " FROM listings l"
            + " WHERE l.state <> 'ARCHIVED' ORDER BY l.id LIMIT :limit";
    /** E06S9-D9: the page after the cursor. */
    private static final String UNARCHIVED_NEXT = "SELECT " + ROW_COLUMNS + " FROM listings l"
            + " WHERE l.state <> 'ARCHIVED' AND l.id > :after ORDER BY l.id LIMIT :limit";
    /**
     * listing-publish BR-12, E06S9-D10: the open takedowns of the other listings of the unit and transaction type created
     * before the listing (by created time, then id) that no handling row covers, in (taken-down time, id) order.
     */
    private static final String OPEN_MARKS = "SELECT t.id, t.listing_id, o.code, t.reason_group, t.note,"
            + " t.taken_down_by, t.taken_down_at FROM listings l"
            + " JOIN listings o ON o.unit_id = l.unit_id AND o.transaction_type = l.transaction_type"
            + " AND (o.created_at, o.id) < (l.created_at, l.id)"
            + " JOIN listing_takedowns t ON t.listing_id = o.id AND t.reinstated_at IS NULL"
            + " WHERE l.id = :listingId"
            + " AND NOT EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id)"
            + " ORDER BY t.taken_down_at, t.id";
    /**
     * E06S9-D12: the open-mark subquery of the listing aliased {@code l}, the predicate of {@link #OPEN_MARKS}; one
     * constant for {@link #MARKED_IDS} and the internal list's condition (listing-publish E06S16a-D5), so they cannot
     * drift.
     */
    private static final String OPEN_MARK_OF_L = "(SELECT 1 FROM listings o JOIN listing_takedowns t"
            + " ON t.listing_id = o.id AND t.reinstated_at IS NULL"
            + " WHERE o.unit_id = l.unit_id AND o.transaction_type = l.transaction_type"
            + " AND (o.created_at, o.id) < (l.created_at, l.id)"
            + " AND NOT EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id))";
    /** E06S9-D12: which of the listings given hold an open mark, by the predicate of {@link #OPEN_MARKS}. */
    private static final String MARKED_IDS = "SELECT l.id FROM listings l WHERE l.id IN (:ids) AND EXISTS "
            + OPEN_MARK_OF_L;
    /**
     * listing-publish E06S16a-D4, D5: the internal list's candidates, the columns of {@link #ROW_COLUMNS}, the freshness
     * columns, the publication flag and the live revision's terms columns (at most one live revision by
     * uq_listing_revisions_live); the conditions of the criteria follow as fixed fragments.
     */
    private static final String LIST_CANDIDATES = "SELECT " + ROW_COLUMNS + ", l.freshness_confirmed_on,"
            + " l.freshness_latest_valid, EXISTS (SELECT 1 FROM listing_publications p WHERE p.listing_id = l.id),"
            + " r.id, r.terms_source, r.terms_pending_start_date, r.terms_captured_at, r.terms_monthly_rent,"
            + " r.terms_deposit_basis, r.terms_deposit_months, r.terms_deposit_amount, r.terms_minimum_term_months,"
            + " r.terms_payment_period_months"
            + " FROM listings l LEFT JOIN listing_revisions r ON r.listing_id = l.id AND r.status = 'LIVE'";
    /** E06S16a-D5: only listings stored in the state bound. */
    private static final String LIST_STATE = "l.state = :state";
    /** E06S16a-D5: only listings not stored as archived. */
    private static final String LIST_NOT_ARCHIVED = "l.state <> 'ARCHIVED'";
    /** E06S16a-D5: only listings with a publication row. */
    private static final String LIST_PUBLISHED =
            "EXISTS (SELECT 1 FROM listing_publications p WHERE p.listing_id = l.id)";
    /** E06S16a-D5: only listings with a live revision. */
    private static final String LIST_LIVE = "r.id IS NOT NULL";
    /** E06S16a-D5: only listings whose freshness does not hold: the negation of FreshnessPolicy.holds on its columns. */
    private static final String LIST_NOT_FRESH =
            "(l.freshness_latest_valid AND l.freshness_confirmed_on >= :notFreshBound) IS NOT TRUE";
    /** E06S16a-D5: only listings confirmed on or before the reconfirmation bound. */
    private static final String LIST_CONFIRMED_ON_OR_BEFORE = "l.freshness_confirmed_on <= :confirmedOnOrBefore";
    /** E06S16a-D5: only listings with an open mark, by the predicate {@link #MARKED_IDS} reads. */
    private static final String LIST_MARKED = "EXISTS " + OPEN_MARK_OF_L;
    /** E06S16a-D5: only listings without an open mark. */
    private static final String LIST_NOT_MARKED = "NOT EXISTS " + OPEN_MARK_OF_L;
    /** E06S16a-D4: the chunk below the cursor. */
    private static final String LIST_BEFORE = "l.id < :before";
    /** listing-detail E07S15b-D7: the code lookup's one candidate, on uq_listings_code. */
    private static final String LIST_BY_CODE = " WHERE l.code = :code";
    /** E06S16a-D4: the list's order and chunk size, total on the primary key. */
    private static final String LIST_ORDER = " ORDER BY l.id DESC LIMIT :limit";
    /** E06S16a-D5: the fee rows of the candidates' live revisions, in (revision, fee number) order. */
    private static final String LIVE_FEES = "SELECT revision_id, fee_no, name, basis, amount, charge_unit"
            + " FROM listing_revision_fees WHERE revision_id IN (:ids) ORDER BY revision_id, fee_no";
    /** listing-publish E06S16a-D6: a listing's history, newest first, on idx_listing_history_listing. */
    private static final String HISTORY_SELECT = "SELECT h.id, h.action, h.revision_no, h.actor_user_id,"
            + " h.occurred_at FROM listing_history h WHERE h.listing_id = :listingId";
    /** E06S16a-D6: the page after the cursor's row of that listing; an id that is no such row makes it null. */
    private static final String HISTORY_AFTER = " AND (h.occurred_at, h.id) < (SELECT a.occurred_at, a.id"
            + " FROM listing_history a WHERE a.id = :after AND a.listing_id = :listingId)";
    /** E06S16a-D6: the history's order, total by the unique id. */
    private static final String HISTORY_ORDER = " ORDER BY h.occurred_at DESC, h.id DESC LIMIT :limit";
    /** E06S9-D12: the unit and mode's listings created before, newest first, each with its archive record. */
    private static final String EARLIER_LISTINGS = "SELECT o.id, o.code, o.unit_id, o.transaction_type,"
            + " o.agreement_id, o.state, o.created_by, o.created_at, o.row_version, a.reason_group, a.note,"
            + " a.archived_by, a.archived_at, a.state_before FROM listings l"
            + " JOIN listings o ON o.unit_id = l.unit_id AND o.transaction_type = l.transaction_type"
            + " AND (o.created_at, o.id) < (l.created_at, l.id)"
            + " LEFT JOIN listing_archives a ON a.listing_id = o.id"
            + " WHERE l.id = :listingId ORDER BY o.created_at DESC, o.id DESC LIMIT :limit";
    /** E06S9-D12: each listing's newest takedowns, a window per listing, each with whether a handling covers it. */
    private static final String TAKEDOWNS = "SELECT w.id, w.listing_id, w.reason_group, w.note, w.taken_down_by,"
            + " w.taken_down_at, w.state_before, w.reinstated_by, w.reinstated_at, w.reinstatement_note, w.handled"
            + " FROM (SELECT t.*, EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id)"
            + " AS handled, row_number() OVER (PARTITION BY t.listing_id ORDER BY t.taken_down_at DESC, t.id DESC)"
            + " AS position FROM listing_takedowns t WHERE t.listing_id IN (:ids)) w"
            + " WHERE w.position <= :perListing ORDER BY w.listing_id, w.taken_down_at DESC, w.id DESC";
    /** E06S9-D12: the listings whose open takedown no handling covers, newest id first, on uq_listing_takedowns_open. */
    private static final String OPEN_TAKEDOWN_LISTINGS_FIRST = "SELECT " + ROW_COLUMNS + " FROM listing_takedowns t"
            + " JOIN listings l ON l.id = t.listing_id WHERE t.reinstated_at IS NULL"
            + " AND NOT EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id)"
            + " ORDER BY t.listing_id DESC LIMIT :limit";
    /** E06S9-D12: the page before the cursor. */
    private static final String OPEN_TAKEDOWN_LISTINGS_NEXT = "SELECT " + ROW_COLUMNS + " FROM listing_takedowns t"
            + " JOIN listings l ON l.id = t.listing_id WHERE t.reinstated_at IS NULL AND t.listing_id < :before"
            + " AND NOT EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id)"
            + " ORDER BY t.listing_id DESC LIMIT :limit";

    /**
     * listing-publish US-2 AC-6, BR-5 (E06-S13 spec 3.4, 5.4): the source's photos that are still in it, processed and
     * free of the mark join the copy, in the source's read order without gaps, the cover with its photo. The rows name the
     * same photos; no photo and no object is written.
     */
    private static final String COPY_PHOTOS = "INSERT INTO listing_revision_photos"
            + " (listing_id, revision_no, photo_id, added_at, position, is_cover)"
            + " SELECT m.listing_id, :copyNo, m.photo_id, :addedAt,"
            + " ROW_NUMBER() OVER (ORDER BY m.position NULLS LAST, m.added_at, m.photo_id), m.is_cover"
            + " FROM listing_revision_photos m JOIN listing_photos p ON p.id = m.photo_id"
            + " WHERE m.listing_id = :listingId AND m.revision_no = :sourceNo AND m.removed_at IS NULL"
            + " AND p.status = 'READY' AND p.barred_at IS NULL";

    private final ListingJpaRepository listings;
    private final ListingRevisionJpaRepository revisions;
    private final ListingRevisionFeeJpaRepository fees;
    private final ListingHistoryJpaRepository history;
    private final ListingFreshnessRecordJpaRepository freshnessRecords;
    private final ListingRevisionReviewJpaRepository reviews;
    private final ListingPublicationJpaRepository publications;
    private final ListingPublicationFeeJpaRepository publicationFees;
    private final ListingPhotoJpaRepository photos;
    private final ListingEntityMapper mapper;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Inserts the listing's row and flushes, so the two unique indexes refuse a second open listing of the agreement or
     * a taken code here, where they are translated, and not later at commit; then its revisions and history rows,
     * flushed (their foreign keys need the listing's row first).
     */
    @Override
    public void insert(Listing listing) {
        ListingEntity saved;
        try {
            saved = listings.saveAndFlush(mapper.toNewEntity(listing));
        } catch (DataIntegrityViolationException e) {
            if (violates(e, OPEN_LISTING_INDEX)) {
                throw new OpenListingExistsException();
            }
            if (violates(e, CODE_INDEX)) {
                throw new ListingCodeTakenException();
            }
            throw e;
        }
        List<ListingRevisionEntity> savedRevisions = revisions.saveAllAndFlush(mapper.toRevisionEntities(listing));
        List<ListingHistoryEntity> savedHistory = history.saveAllAndFlush(mapper.toHistoryEntities(listing));
        entityManager.detach(saved);
        savedRevisions.forEach(entityManager::detach);
        savedHistory.forEach(entityManager::detach);
    }

    @Override
    public Optional<ListingRow> findRow(String listingId) {
        return listings.findById(listingId).map(entity -> {
            ListingRow row = mapper.toRow(entity);
            entityManager.detach(entity);
            return row;
        });
    }

    /** One statement: {@code limit + 1} rows on the unique (listing_id, revision_no) index. */
    @Override
    public ListingRevisionPage findNewestRevisions(String listingId, int limit) {
        List<ListingRevisionEntity> rows = revisions.findNewest(listingId, PageRequest.of(0, limit + 1));
        rows.forEach(entityManager::detach);
        return new ListingRevisionPage(rows.stream().limit(limit).map(mapper::toRevision).toList(),
                rows.size() > limit);
    }

    /** One statement: {@code limit + 1} rows on idx_listings_agreement_id, a total order (created_at, id). */
    @Override
    public ListingRowPage findNewestByAgreement(String agreementId, int limit) {
        List<ListingEntity> rows = listings.findNewest(agreementId, PageRequest.of(0, limit + 1));
        rows.forEach(entityManager::detach);
        return new ListingRowPage(rows.stream().limit(limit).map(mapper::toRow).toList(), rows.size() > limit);
    }

    @Override
    public boolean hasOpen(String agreementId) {
        return listings.existsByAgreementIdAndStateNot(agreementId, ListingState.ARCHIVED);
    }

    @Override
    public boolean existsByCode(String code) {
        return listings.existsByCode(code);
    }

    /**
     * Four statements in this order (listing-publish E06-S2 plan E06S2-P16): the listing row, the working set's
     * revisions, their fee rows, the greatest number last, so the greatest number is never below a number read before
     * it. Whatever mix of two commands the statements see belongs to a command that moved the row version, which
     * {@link #update} then finds moved. Every entity is detached.
     */
    @Override
    public Optional<Listing> findForCommand(String listingId, Integer targetRevisionNoOrNull) {
        Optional<ListingEntity> found = listings.findById(listingId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingEntity row = found.get();
        entityManager.detach(row);
        // no revision is numbered below 1, so 0 selects the open revisions only (plan E06S2-P3)
        int target = targetRevisionNoOrNull == null ? 0 : targetRevisionNoOrNull;
        return Optional.of(loaded(row, OPEN_STATUSES, target));
    }

    /** Two statements: the revision on uq_listing_revisions_number, then its fee rows. */
    @Override
    public Optional<ListingRevision> findRevision(String listingId, int revisionNo) {
        Optional<ListingRevisionEntity> found = revisions.findOne(listingId, revisionNo);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingRevisionEntity entity = found.get();
        entityManager.detach(entity);
        Map<String, List<ListingRevisionFeeEntity>> feesByRevision = feesOf(List.of(entity));
        return Optional.of(mapper.toFullRevision(entity, feesByRevision.getOrDefault(entity.getId(), List.of())));
    }

    @Override
    public Optional<UnitSnapshot> findLiveUnitSnapshot(String listingId) {
        return revisions.findLive(listingId).map(entity -> {
            entityManager.detach(entity);
            return mapper.toUnitSnapshot(entity);
        });
    }

    @Override
    public Optional<Integer> findOpenRevisionNo(String listingId) {
        return revisions.findOpenNumbers(listingId, OPEN_STATUSES).stream().findFirst();
    }

    /**
     * listing-publish E06-S2 spec E06S2-D19, plan E06S2-P7: the listing row's guarded update first, with the stored
     * state when the command changed it (E06-S6 spec E06S6-D6: {@code advanceVersion} otherwise, the statement every
     * other command sends), then each changed revision written as a whole in the aggregate's order (an added or copied
     * one inserted), its fee rows replaced only when its terms were and written with a copy (E06-S4 spec E06S4-D14), then
     * each pending decision (E06S4-D8), then the pending history; every entity detached. A revision index or decision key
     * violation here means a row was written without moving the listing's version: the backstop answers it as a
     * concurrent change. A command without a copy or a decision sends the statements it sent before E06-S4. The pending
     * stop record change of a stop command (E06-S8 spec E06S8-D4) is written after the decisions and before the history;
     * a command without one sends no stop statement.
     */
    @Override
    public void update(Listing listing) {
        int written = listing.stateChanged()
                ? listings.advanceVersionAndState(listing.id(), listing.rowVersion(), listing.updatedAt(),
                listing.state().name())
                : listings.advanceVersion(listing.id(), listing.rowVersion(), listing.updatedAt());
        if (written == 0) {
            throw new ListingChangedException();
        }
        writeRevisionChanges(listing);
        writePublication(listing, listing.updatedAt());
        for (RevisionDecision decision : listing.pendingDecisions()) {
            insertDecision(listing.id(), decision);
        }
        for (TakedownHandling handling : listing.pendingHandlings()) {
            insertStopRecord(entityManager.createNativeQuery(INSERT_HANDLING)
                    .setParameter("takedownId", handling.takedownId())
                    .setParameter("listingId", handling.listingId())
                    .setParameter("revisionNo", handling.revisionNo())
                    .setParameter("note", handling.note().text())
                    .setParameter("handledBy", handling.handledBy())
                    .setParameter("handledAt", handling.handledAt()), HANDLING_KEY);
        }
        writeStopChange(listing);
        history.saveAllAndFlush(mapper.toHistoryEntities(listing)).forEach(entityManager::detach);
    }

    /** One statement on the primary key, {@code FOR UPDATE} (E06-S6 spec E06S6-D5 step (8)). */
    @Override
    public Optional<Long> lockRow(String listingId) {
        return listings.lockRow(listingId);
    }

    /** One statement on uq_listing_revisions_approved (E06-S6 spec E06S6-D7). */
    @Override
    public Optional<Integer> findApprovedRevisionNo(String listingId) {
        return revisions.findApprovedNumber(listingId);
    }

    /**
     * Four statements, as {@link #findForCommand} reads them (E06-S6 spec E06S6-D5 step (6)): the listing row, the
     * target, the approved and the live revisions, their fee rows, the greatest number. Every entity is detached.
     */
    @Override
    public Optional<Listing> findForPutLive(String listingId, Integer targetRevisionNoOrNull) {
        Optional<ListingEntity> found = listings.findById(listingId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingEntity row = found.get();
        entityManager.detach(row);
        // no revision is numbered below 1, so 0 selects the approved and live revisions only
        int target = targetRevisionNoOrNull == null ? 0 : targetRevisionNoOrNull;
        return Optional.of(loaded(row, PUT_LIVE_STATUSES, target));
    }

    /**
     * One statement over the two stop tables on their open-record indexes (listing-publish E06-S8 spec E06S8-D4, D5 step
     * (4)): the open pause and the open takedown of the listing, each possibly none. The record's listing is the id asked.
     *
     * @throws IllegalStateException two open records of one kind, which the open-record indexes forbid
     */
    @Override
    public OpenStops findOpenStops(String listingId) {
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(FIND_OPEN_STOPS)
                .setParameter("listingId", listingId).getResultList());
        PauseRecord pause = null;
        TakedownRecord takedown = null;
        for (Object[] row : rows) {
            if ("PAUSE".equals(row[0])) {
                if (pause != null) {
                    throw new IllegalStateException("a listing has at most one open pause");
                }
                pause = PauseRecord.opened((String) row[1], listingId, PauseReasonGroup.valueOf((String) row[2]),
                        new StopNote((String) row[3]), (String) row[4], instantOf(row[5]));
            } else {
                if (takedown != null) {
                    throw new IllegalStateException("a listing has at most one open takedown");
                }
                takedown = TakedownRecord.opened((String) row[1], listingId,
                        TakedownReasonGroup.valueOf((String) row[2]), new StopNote((String) row[3]), (String) row[4],
                        instantOf(row[5]), ListingState.valueOf((String) row[6]));
            }
        }
        return new OpenStops(pause, takedown);
    }

    /**
     * E06S8-D4: the command's one stop record change, inside its guarded write. An insert the open-record index refuses
     * is a record written without moving the listing's version: answered as a concurrent change; a close must touch one
     * open row, else another command closed it first. Any other failure is rethrown.
     */
    private void writeStopChange(Listing listing) {
        Optional<StopChange> pending = listing.pendingStopChange();
        if (pending.isEmpty()) {
            return;
        }
        switch (pending.get()) {
            case StopChange.PauseOpened opened -> insertStopRecord(entityManager.createNativeQuery(INSERT_PAUSE)
                    .setParameter("id", opened.pause().id())
                    .setParameter("listingId", listing.id())
                    .setParameter("reasonGroup", opened.pause().reasonGroup().name())
                    .setParameter("note", opened.pause().note().text())
                    .setParameter("pausedBy", opened.pause().pausedBy())
                    .setParameter("pausedAt", opened.pause().pausedAt()), PAUSE_OPEN_INDEX);
            case StopChange.PauseClosed closed -> closeStopRecord(entityManager.createNativeQuery(CLOSE_PAUSE)
                    .setParameter("id", closed.pause().id())
                    .setParameter("by", closed.pause().resumedByOrNull())
                    .setParameter("at", closed.pause().resumedAtOrNull()));
            case StopChange.TakedownOpened opened -> insertStopRecord(entityManager.createNativeQuery(INSERT_TAKEDOWN)
                    .setParameter("id", opened.takedown().id())
                    .setParameter("listingId", listing.id())
                    .setParameter("reasonGroup", opened.takedown().reasonGroup().name())
                    .setParameter("note", opened.takedown().note().text())
                    .setParameter("takenDownBy", opened.takedown().takenDownBy())
                    .setParameter("takenDownAt", opened.takedown().takenDownAt())
                    .setParameter("stateBefore", opened.takedown().stateBefore().name()), TAKEDOWN_OPEN_INDEX);
            case StopChange.TakedownClosed closed -> closeStopRecord(entityManager.createNativeQuery(CLOSE_TAKEDOWN)
                    .setParameter("id", closed.takedown().id())
                    .setParameter("by", closed.takedown().reinstatedByOrNull())
                    .setParameter("at", closed.takedown().reinstatedAtOrNull())
                    .setParameter("note", closed.takedown().reinstatementNoteOrNull().text()));
            case StopChange.Archived archived -> writeArchive(archived.archive());
        }
    }

    /**
     * E06S9-D4, D5: the archive record inserted (its primary key refuses a second archive as a concurrent change), then
     * the listing's stored public fingerprint deleted, so the listing job never compares against a verdict of before.
     */
    private void writeArchive(ArchiveRecord archive) {
        insertStopRecord(entityManager.createNativeQuery(INSERT_ARCHIVE)
                .setParameter("listingId", archive.listingId())
                .setParameter("reasonGroup", archive.reasonGroup().name())
                .setParameter("note", archive.noteOrNull() == null ? null : archive.noteOrNull().text())
                .setParameter("archivedBy", archive.archivedByOrNull())
                .setParameter("archivedAt", archive.archivedAt())
                .setParameter("stateBefore", archive.stateBefore().name()), ARCHIVE_KEY);
        entityManager.createNativeQuery(DELETE_FINGERPRINT).setParameter(1, archive.listingId()).executeUpdate();
    }

    private void insertStopRecord(jakarta.persistence.Query insert, String openIndex) {
        try {
            insert.executeUpdate();
        } catch (PersistenceException | DataIntegrityViolationException e) {
            if (violates(e, openIndex)) {
                throw new ListingChangedException();
            }
            throw e;
        }
    }

    private static void closeStopRecord(jakarta.persistence.Query close) {
        if (close.executeUpdate() != 1) {
            throw new ListingChangedException();
        }
    }

    /**
     * listing-publish E06-S6 spec E06S6-D6, D7: the two invariants of the caller first, nothing written when one fails;
     * then the listing row's guarded update with the summary and the state, then the listing's revision rows in the
     * aggregate's order, then the record, its history row and the listing's pending history by {@code persist}, one
     * flush, every entity detached.
     */
    @Override
    public void recordFreshnessWithPutLive(Listing listing, long loadedRowVersion, Instant now, FreshnessSummary next,
                                           FreshnessRecord record, ListingHistoryEntry entry) {
        if (listing.rowVersion() != loadedRowVersion || record.listingRowVersion() != loadedRowVersion + 1) {
            throw new IllegalStateException("a record that puts live is written on the version its listing was loaded with");
        }
        if (listings.recordFreshnessAndState(listing.id(), loadedRowVersion, now, next.confirmedOnOrNull(),
                next.latestValidOrNull(), listing.state().name()) == 0) {
            throw new ListingChangedException();
        }
        writeRevisionChanges(listing);
        writePublication(listing, now);
        ListingFreshnessRecordEntity recordRow = mapper.toFreshnessRecordEntity(record);
        ListingHistoryEntity historyRow = ListingEntityMapper.toHistoryEntity(listing.id(), entry);
        List<ListingHistoryEntity> pendingHistory = mapper.toHistoryEntities(listing);
        entityManager.persist(recordRow);
        entityManager.persist(historyRow);
        pendingHistory.forEach(entityManager::persist);
        entityManager.flush();
        entityManager.detach(recordRow);
        entityManager.detach(historyRow);
        pendingHistory.forEach(entityManager::detach);
    }

    /**
     * Each changed revision written as a whole in the aggregate's order, its fee rows as {@link #update} writes them; a
     * copy then takes over the source's photos (listing-publish US-2 AC-6, BR-5; E06-S13 spec 5.4).
     */
    private void writeRevisionChanges(Listing listing) {
        for (RevisionChange change : listing.pendingRevisionChanges()) {
            ListingRevision revision = change.revision();
            entityManager.detach(saveRevision(mapper.toRevisionEntity(listing.id(), revision)));
            if (change.kind() == RevisionChangeKind.TERMS_REPLACED) {
                fees.deleteByRevisionId(revision.id());
                fees.saveAllAndFlush(mapper.toFeeEntities(revision)).forEach(entityManager::detach);
            }
            if (change.kind() == RevisionChangeKind.COPIED) {
                fees.saveAllAndFlush(mapper.toFeeEntities(revision)).forEach(entityManager::detach);
                entityManager.createNativeQuery(COPY_PHOTOS)
                        .setParameter("copyNo", revision.revisionNo())
                        .setParameter("addedAt", revision.createdAt())
                        .setParameter("listingId", listing.id())
                        .setParameter("sourceNo", revision.copiedFromRevisionNoOrNull())
                        .executeUpdate();
            }
        }
    }

    /** One statement on the primary key: the two unmapped columns (plan E06S3-P2). */
    @Override
    public FreshnessSummary findFreshnessSummary(String listingId) {
        return listings.findFreshnessColumns(listingId)
                .map(columns -> new FreshnessSummary(columns.getConfirmedOn(), columns.getLatestValid()))
                .orElse(FreshnessSummary.none());
    }

    /** One statement on uq_listing_freshness_records_version; the entity is detached. */
    @Override
    public Optional<FreshnessRecord> findLatestFreshnessRecord(String listingId) {
        return freshnessRecords.findFirstByListingIdOrderByListingRowVersionDesc(listingId).map(entity -> {
            entityManager.detach(entity);
            return mapper.toFreshnessRecord(entity);
        });
    }

    /**
     * listing-publish E06-S3 spec E06S3-D6: the listing row's guarded update first, which takes the row's lock and moves
     * its version, time and summary together; then the record and the history row by {@code persist}, so no merge
     * SELECT precedes them, one flush, both detached: three statements. A violation of the record's unique row version
     * is not translated (plan E06S3-P14): the guarded update alone decides a concurrent record.
     */
    @Override
    public void recordFreshness(String listingId, long loadedRowVersion, Instant now, FreshnessSummary next,
                                FreshnessRecord record, ListingHistoryEntry entry) {
        if (listings.recordFreshness(listingId, loadedRowVersion, now, next.confirmedOnOrNull(),
                next.latestValidOrNull()) == 0) {
            throw new ListingChangedException();
        }
        ListingFreshnessRecordEntity recordRow = mapper.toFreshnessRecordEntity(record);
        ListingHistoryEntity historyRow = ListingEntityMapper.toHistoryEntity(listingId, entry);
        entityManager.persist(recordRow);
        entityManager.persist(historyRow);
        entityManager.flush();
        entityManager.detach(recordRow);
        entityManager.detach(historyRow);
    }

    /** One statement on idx_listings_freshness_due: the first chunk, or the chunk after the cursor's (date, id). */
    @Override
    public List<ReconfirmationCandidate> findReconfirmationCandidates(LocalDate confirmedOnOrBefore,
                                                                      ReconfirmationCandidate afterOrNull, int limit) {
        List<ListingJpaRepository.ReconfirmationRow> rows = afterOrNull == null
                ? listings.findDueFirst(confirmedOnOrBefore, limit)
                : listings.findDueAfter(confirmedOnOrBefore, afterOrNull.summary().confirmedOnOrNull(),
                afterOrNull.listingId(), limit);
        return rows.stream()
                .map(row -> new ReconfirmationCandidate(row.getId(), row.getCode(), row.getAgreementId(),
                        ListingState.valueOf(row.getState()),
                        new FreshnessSummary(row.getConfirmedOn(), row.getLatestValid())))
                .toList();
    }

    /**
     * Four statements, as {@link #findForCommand} reads them (listing-publish E06-S4 plan E06S4-P2): the listing row, the
     * target, the approved revision still waiting and the live revision, their fee rows, the greatest number. Every
     * entity is detached.
     */
    @Override
    public Optional<Listing> findForReview(String listingId, int revisionNo) {
        Optional<ListingEntity> found = listings.findById(listingId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingEntity row = found.get();
        entityManager.detach(row);
        return Optional.of(loaded(row, REVIEW_STATUSES, revisionNo));
    }

    /** One statement for the set, none for an empty one (plan E06S4-P4). */
    @Override
    public Map<String, Set<String>> findAuthors(Collection<String> revisionIds) {
        if (revisionIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<String>> authors = new HashMap<>();
        for (ListingRevisionJpaRepository.AuthorRow row : revisions.findAuthorRows(List.copyOf(revisionIds))) {
            authors.computeIfAbsent(row.getRevisionId(), id -> new HashSet<>()).add(row.getAuthorId());
        }
        Map<String, Set<String>> answer = new HashMap<>();
        authors.forEach((revisionId, authorIds) -> answer.put(revisionId, Set.copyOf(authorIds)));
        return Map.copyOf(answer);
    }

    /** One statement on idx_listing_revisions_review_queue: the first chunk, or the chunk after the cursor. */
    @Override
    public List<ReviewCandidate> findReviewCandidates(Instant afterSubmittedAtOrNull, String afterRevisionIdOrNull,
                                                      int limit) {
        List<ListingRevisionJpaRepository.ReviewRow> rows = afterSubmittedAtOrNull == null || afterRevisionIdOrNull == null
                ? revisions.findReviewFirst(limit)
                : revisions.findReviewAfter(afterSubmittedAtOrNull, afterRevisionIdOrNull, limit);
        return rows.stream().map(mapper::toCandidate).toList();
    }

    /** One statement; the entity is detached. */
    @Override
    public Optional<RevisionDecision> findDecision(String listingId, int revisionNo) {
        return reviews.findOne(listingId, revisionNo).map(entity -> {
            entityManager.detach(entity);
            return mapper.toDecision(entity, revisionNo);
        });
    }

    /**
     * The working set of {@code row} at the statuses given and the target, with their fees and the greatest number, in
     * that statement order: the working set's revisions, their fee rows, the greatest number last.
     */
    private Listing loaded(ListingEntity row, List<RevisionStatus> statuses, int target) {
        List<ListingRevisionEntity> workingSet = revisions.findWorkingSet(row.getId(), statuses, target,
                PageRequest.of(0, WORKING_SET_LIMIT));
        workingSet.forEach(entityManager::detach);
        Map<String, List<ListingRevisionFeeEntity>> feesByRevision = feesOf(workingSet);
        Integer newest = revisions.findNewestNumber(row.getId());
        List<ListingRevision> loaded = workingSet.stream()
                .map(entity -> mapper.toFullRevision(entity, feesByRevision.getOrDefault(entity.getId(), List.of())))
                .toList();
        return Listing.loadForCommand(row.getId(), ListingCode.of(row.getCode()), row.getUnitId(),
                row.getTransactionType(), row.getAgreementId(), row.getState(), row.getCreatedBy(), row.getCreatedAt(),
                row.getUpdatedAt(), row.getRowVersion() == null ? 0L : row.getRowVersion(),
                newest == null ? 0 : newest, loaded);
    }

    /**
     * Inserts the decision by {@code persist}, so no merge SELECT precedes it, and flushes, so the primary key refuses a
     * second decision here: a row written without moving the listing's version, answered as a concurrent change (spec
     * 3.3's backstop). Any other failure is rethrown.
     */
    private void insertDecision(String listingId, RevisionDecision decision) {
        ListingRevisionReviewEntity row = mapper.toReviewEntity(listingId, decision);
        try {
            entityManager.persist(row);
            entityManager.flush();
        } catch (PersistenceException | DataIntegrityViolationException e) {
            if (violates(e, DECISION_KEY)) {
                throw new ListingChangedException();
            }
            throw e;
        }
        entityManager.detach(row);
    }

    private ListingRevisionEntity saveRevision(ListingRevisionEntity entity) {
        try {
            return revisions.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, OPEN_REVISION_INDEX) || violates(e, REVISION_NUMBER_INDEX)
                    || violates(e, APPROVED_REVISION_INDEX) || violates(e, LIVE_REVISION_INDEX)) {
                throw new ListingChangedException();
            }
            throw e;
        }
    }

    /** One statement for the fee rows of the given revisions, none for no revision; every entity detached. */
    private Map<String, List<ListingRevisionFeeEntity>> feesOf(List<ListingRevisionEntity> revisionRows) {
        if (revisionRows.isEmpty()) {
            return Map.of();
        }
        List<ListingRevisionFeeEntity> rows = fees.findOfRevisions(
                revisionRows.stream().map(ListingRevisionEntity::getId).toList());
        rows.forEach(entityManager::detach);
        return rows.stream().collect(Collectors.groupingBy(row -> row.getId().getRevisionId()));
    }

    /**
     * Two statements (listing-publish E06-S7 spec E06S7-D5 step (1)): the row on uq_listing_publications_code, then its
     * fee rows in fee number order on the primary key; every entity detached.
     */
    @Override
    public Optional<ListingPublication> findPublication(String code) {
        Optional<ListingPublicationEntity> found = publications.findByCode(code);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingPublicationEntity row = found.get();
        entityManager.detach(row);
        List<ListingPublicationFeeEntity> feeRows = publicationFees.findOfListing(row.getListingId());
        feeRows.forEach(entityManager::detach);
        return Optional.of(mapper.toPublication(row, feeRows));
    }

    /** One statement on ix_listing_publications_unit (E06S7-D13): at most the listings of one unit, in id order. */
    @Override
    public List<String> findPublishedListingIds(String unitId) {
        return publications.findListingIdsOfUnit(unitId);
    }

    /** E06S7c-D2 step 2: one statement on listing_publications_pkey, the first page or the page after the cursor. */
    @Override
    @SuppressWarnings("unchecked")
    public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
        jakarta.persistence.Query query = afterListingIdOrNull == null
                ? entityManager.createNativeQuery(FIRST_PAGE)
                : entityManager.createNativeQuery(NEXT_PAGE).setParameter("after", afterListingIdOrNull);
        return List.copyOf((List<String>) query.setParameter("limit", limit).getResultList());
    }

    /**
     * E06S7c-D3: two statements, none for an empty set: the candidates (the listing row, the publication row's terms
     * columns and the stored fingerprint by a left join), then the fee rows of all of them in (listing, fee number)
     * order; a listing without a publication row is not joined. Each row is mapped by the column readers, which fail
     * closed on a type they do not know.
     */
    @Override
    public List<PublicationCandidate> findPublicationCandidates(Collection<String> listingIds) {
        if (listingIds.isEmpty()) {
            return List.of();
        }
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(CANDIDATES).setParameter("ids", listingIds)
                .getResultList());
        Map<String, List<RevisionTerms.Fee>> feesByListing = publishedFeesOf(listingIds);
        return rows.stream().map(row -> candidateOf(row, feesByListing.getOrDefault((String) row[0], List.of())))
                .toList();
    }

    /**
     * listing-search E07-S13 spec E07S13-D8, E07-S8 spec 5.3 (E07S8-D9), E07-S9 spec 5.1 (E07S9-D1): the first chunk or
     * the chunk after the cursor, in the province and wards and between the rents of the criteria, each when set, by the
     * full sort tuple of the criteria's order; then, when any row came, the fee rows of all of them in (listing, fee
     * number) order. Native SQL composed of fixed fragments only, every value bound; each row is mapped by the column
     * readers, which fail closed on a type they do not know.
     */
    @Override
    public List<PublicListCandidate> findPublicListCandidates(LocalDate confirmedOnOrAfter, PublicListCriteria criteria,
                                                              PublicListCursor afterOrNull, int limit) {
        jakarta.persistence.Query query = entityManager.createNativeQuery(publicListStatement(criteria,
                afterOrNull != null));
        if (criteria.provinceCodeOrNull() != null) {
            query.setParameter("province", criteria.provinceCodeOrNull());
        }
        if (!criteria.wardCodes().isEmpty()) {
            query.setParameter("wards", criteria.wardCodes());
        }
        if (criteria.rentFromOrNull() != null) {
            query.setParameter("rentFrom", criteria.rentFromOrNull());
        }
        if (criteria.rentToOrNull() != null) {
            query.setParameter("rentTo", criteria.rentToOrNull());
        }
        if (afterOrNull != null) {
            query.setParameter("c", afterOrNull.confirmedOn())
                    .setParameter("w", afterOrNull.wentLiveAt())
                    .setParameter("code", afterOrNull.code());
            if (criteria.order() != PublicListOrder.LATEST_CONFIRMED) {
                query.setParameter("r", afterOrNull.monthlyRent());
            }
        }
        List<Object[]> rows = resultRows(query.setParameter("bound", confirmedOnOrAfter)
                .setParameter("limit", limit)
                .getResultList());
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<RevisionTerms.Fee>> feesByListing = publishedFeesOf(
                rows.stream().map(row -> (String) row[0]).toList());
        return rows.stream()
                .map(row -> publicListCandidateOf(row, feesByListing.getOrDefault((String) row[0], List.of())))
                .toList();
    }

    /**
     * listing-search E07-S8 spec 5.3: the list statement of the criteria, composed of the fixed fragments above only;
     * no value of the criteria enters it, the province, the wards, the rents and the cursor are bound by name.
     */
    private static String publicListStatement(PublicListCriteria criteria, boolean afterCursor) {
        StringBuilder statement = new StringBuilder(PUBLIC_LIST_SELECT);
        if (criteria.provinceCodeOrNull() != null) {
            statement.append(PUBLIC_LIST_PROVINCE);
        }
        if (!criteria.wardCodes().isEmpty()) {
            statement.append(PUBLIC_LIST_WARDS);
        }
        if (criteria.rentFromOrNull() != null) {
            statement.append(PUBLIC_LIST_RENT_FROM);
        }
        if (criteria.rentToOrNull() != null) {
            statement.append(PUBLIC_LIST_RENT_TO);
        }
        if (afterCursor) {
            statement.append(switch (criteria.order()) {
                case LATEST_CONFIRMED -> PUBLIC_LIST_AFTER;
                case RENT_ASC -> PUBLIC_LIST_AFTER_RENT_ASC;
                case RENT_DESC -> PUBLIC_LIST_AFTER_RENT_DESC;
            });
        }
        return statement.append(switch (criteria.order()) {
            case LATEST_CONFIRMED -> PUBLIC_LIST_ORDER;
            case RENT_ASC -> PUBLIC_LIST_ORDER_RENT_ASC;
            case RENT_DESC -> PUBLIC_LIST_ORDER_RENT_DESC;
        }).toString();
    }

    /**
     * listing-detail E07-S4 spec E07S4-D8: the first chunk or the chunk after the code; then, when any row came, the fee
     * rows of all of them in (listing, fee number) order. Native SQL composed of fixed fragments only, every value bound,
     * read by the column readers as {@link #findPublicListCandidates} reads its own.
     */
    @Override
    public List<SitemapCandidate> findSitemapCandidates(LocalDate confirmedOnOrAfter, String afterCodeOrNull,
                                                        int limit) {
        jakarta.persistence.Query query = afterCodeOrNull == null
                ? entityManager.createNativeQuery(SITEMAP_SELECT + SITEMAP_ORDER)
                : entityManager.createNativeQuery(SITEMAP_SELECT + SITEMAP_AFTER + SITEMAP_ORDER)
                        .setParameter("after", afterCodeOrNull);
        List<Object[]> rows = resultRows(query.setParameter("bound", confirmedOnOrAfter)
                .setParameter("limit", limit)
                .getResultList());
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<RevisionTerms.Fee>> feesByListing = publishedFeesOf(
                rows.stream().map(row -> (String) row[0]).toList());
        return rows.stream()
                .map(row -> sitemapCandidateOf(row, feesByListing.getOrDefault((String) row[0], List.of())))
                .toList();
    }

    /**
     * E07S13-D10: two statements, none for no code: the rows of the codes on uq_listing_publications_code, then, when any
     * came, their fee rows in (listing, fee number) order on the primary key; every entity detached, each publication
     * built as {@link #findPublication} builds it.
     */
    @Override
    public List<ListingPublication> findPublications(Collection<String> codes) {
        if (codes.isEmpty()) {
            return List.of();
        }
        List<ListingPublicationEntity> rows = publications.findByCodeIn(codes);
        rows.forEach(entityManager::detach);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<ListingPublicationFeeEntity> feeRows = publicationFees.findOfListings(
                rows.stream().map(ListingPublicationEntity::getListingId).toList());
        feeRows.forEach(entityManager::detach);
        Map<String, List<ListingPublicationFeeEntity>> feesByListing = feeRows.stream()
                .collect(Collectors.groupingBy(fee -> fee.getId().getListingId()));
        return rows.stream()
                .map(row -> mapper.toPublication(row, feesByListing.getOrDefault(row.getListingId(), List.of())))
                .toList();
    }

    /** The fee rows of the publications of those listings, as published terms' fees in fee number order; one statement. */
    private Map<String, List<RevisionTerms.Fee>> publishedFeesOf(Collection<String> listingIds) {
        List<Object[]> feeRows = resultRows(entityManager.createNativeQuery(CANDIDATE_FEES)
                .setParameter("ids", listingIds).getResultList());
        Map<String, List<RevisionTerms.Fee>> feesByListing = new HashMap<>();
        for (Object[] fee : feeRows) {
            feesByListing.computeIfAbsent((String) fee[0], id -> new ArrayList<>()).add(new RevisionTerms.Fee(
                    (String) fee[2], FeeBasis.valueOf((String) fee[3]), longOf(fee[4]),
                    fee[5] == null ? null : ChargeUnit.valueOf((String) fee[5])));
        }
        return feesByListing;
    }

    /**
     * E06S7c-D4: one statement, the update guarded by the values read, or the insert that does nothing on a conflict. The
     * KT-1 dates read and written (E07S3-D10) are bound through a CAST, so a null binds with its type.
     */
    @Override
    public boolean saveFingerprint(String listingId, PublicFingerprint readOrNull, PublicFingerprint next,
                                   Instant evaluatedAt) {
        jakarta.persistence.Query write = readOrNull == null
                ? entityManager.createNativeQuery(INSERT_FINGERPRINT)
                : entityManager.createNativeQuery(UPDATE_FINGERPRINT)
                        .setParameter("readVisible", readOrNull.visible())
                        .setParameter("readVersion", readOrNull.listingRowVersion())
                        .setParameter("readVisitedOn", readOrNull.visitedOnOrNull())
                        .setParameter("readInterior", readOrNull.interiorPhotos())
                        .setParameter("readExterior", readOrNull.exteriorPhotos());
        return write.setParameter("id", listingId)
                .setParameter("visible", next.visible())
                .setParameter("version", next.listingRowVersion())
                .setParameter("visitedOn", next.visitedOnOrNull())
                .setParameter("interior", next.interiorPhotos())
                .setParameter("exterior", next.exteriorPhotos())
                .setParameter("at", evaluatedAt)
                .executeUpdate() == 1;
    }

    /** listing-detail E07-S4 spec E07S4-D7: one guarded statement on the primary key; no row written is no error. */
    @Override
    public void markPublicChanged(String listingId, Instant at) {
        entityManager.createNativeQuery(MARK_PUBLIC_CHANGED)
                .setParameter("at", at)
                .setParameter("id", listingId)
                .executeUpdate();
    }

    /** E06S7c-D6: one statement on the primary key, none for an empty set. */
    @Override
    public void deleteFingerprints(Collection<String> listingIds) {
        if (listingIds.isEmpty()) {
            return;
        }
        entityManager.createNativeQuery(DELETE_FINGERPRINTS).setParameter("ids", listingIds).executeUpdate();
    }

    /** E06S7c-D2 step 1: one upsert; a row returned means this call took the lease. */
    @Override
    public boolean claimEvaluationLease(String token, Instant now, Instant until) {
        return !entityManager.createNativeQuery(CLAIM_LEASE)
                .setParameter("token", token)
                .setParameter("until", until)
                .setParameter("now", now)
                .getResultList().isEmpty();
    }

    /** E06S7c-D2 step 4: one statement on the primary key, guarded by the token. */
    @Override
    public void releaseEvaluationLease(String token, Instant now) {
        entityManager.createNativeQuery(RELEASE_LEASE)
                .setParameter("now", now)
                .setParameter("token", token)
                .executeUpdate();
    }

    /** One candidate row of {@link #CANDIDATES}, its terms built as {@code ListingEntityMapper.toPublication} builds them. */
    private static PublicationCandidate candidateOf(Object[] row, List<RevisionTerms.Fee> fees) {
        PublicFingerprint stored = row[18] == null ? null
                : new PublicFingerprint((Boolean) row[18], longOf(row[19]), dateOf(row[20]), (Boolean) row[21],
                        (Boolean) row[22]);
        return new PublicationCandidate(candidateRowOf(row), publishedTermsOf(row, fees),
                new FreshnessSummary(dateOf(row[9]), (Boolean) row[10]), stored);
    }

    /** One row of {@link #PUBLIC_LIST_SELECT}, read as {@link #candidateOf} reads the same columns. */
    private static PublicListCandidate publicListCandidateOf(Object[] row, List<RevisionTerms.Fee> fees) {
        ListingRow listing = candidateRowOf(row);
        return new PublicListCandidate(listing, publishedTermsOf(row, fees),
                new FreshnessSummary(dateOf(row[9]), (Boolean) row[10]), listing.code().value(), instantOf(row[17]));
    }

    /** One row of {@link #SITEMAP_SELECT}: the columns of {@link #PUBLIC_LIST_COLUMNS}, then its own five. */
    private static SitemapCandidate sitemapCandidateOf(Object[] row, List<RevisionTerms.Fee> fees) {
        ListingRow listing = candidateRowOf(row);
        return new SitemapCandidate(listing, publishedTermsOf(row, fees),
                new FreshnessSummary(dateOf(row[9]), (Boolean) row[10]), listing.code().value(), (String) row[18],
                intOrNull(row[19]), (String) row[20], (String) row[21], instantOf(row[17]), instantOf(row[22]));
    }

    /** The listing row from the first nine columns of a candidate. */
    private static ListingRow candidateRowOf(Object[] row) {
        return new ListingRow((String) row[0], ListingCode.of((String) row[1]), (String) row[2],
                TransactionType.valueOf((String) row[3]), (String) row[4], ListingState.valueOf((String) row[5]),
                (String) row[6], instantOf(row[7]), longOf(row[8]));
    }

    /** The publication row's terms from columns 11 to 17 of a candidate, taken at the put-live time. */
    private static RevisionTerms publishedTermsOf(Object[] row, List<RevisionTerms.Fee> fees) {
        return new RevisionTerms(TermsSource.IN_EFFECT, null, instantOf(row[17]), longOf(row[11]),
                new RevisionTerms.Deposit(DepositBasis.valueOf((String) row[12]), intOrNull(row[13]), longOf(row[14])),
                intOrNull(row[15]), intOrNull(row[16]), fees);
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> resultRows(List<?> rows) {
        return (List<Object[]>) rows;
    }

    private static Integer intOrNull(Object valueOrNull) {
        Long value = longOf(valueOrNull);
        return value == null ? null : Math.toIntExact(value);
    }

    /**
     * A time column of a native result (E06S7c-P7): {@code Instant}, {@code OffsetDateTime} or {@code Timestamp}; null for
     * null; any other type is a broken assumption and fails the caller.
     */
    static Instant instantOf(Object valueOrNull) {
        return switch (valueOrNull) {
            case null -> null;
            case Instant instant -> instant;
            case OffsetDateTime offset -> offset.toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalStateException("a time column of an unknown type");
        };
    }

    /** A date column of a native result: {@code LocalDate} or {@code java.sql.Date}; null for null; else refused. */
    static LocalDate dateOf(Object valueOrNull) {
        return switch (valueOrNull) {
            case null -> null;
            case LocalDate date -> date;
            case java.sql.Date date -> date.toLocalDate();
            default -> throw new IllegalStateException("a date column of an unknown type");
        };
    }

    /** A number column of a native result, through {@code Number}; null for null; else refused. */
    static Long longOf(Object valueOrNull) {
        return switch (valueOrNull) {
            case null -> null;
            case Number number -> number.longValue();
            default -> throw new IllegalStateException("a number column of an unknown type");
        };
    }

    /**
     * listing-publish E06-S7 spec E06S7-D3: when a put live succeeded, the listing's publication row is deleted (its fee
     * rows go by the cascade) and the pending one inserted with its fee rows by {@code persist}, its row version one
     * above the deleted row's (0 for none), then flushed and detached; with no pending publication (E06S7-D11) none is
     * written. A resume and a reinstatement write it the same way. The time given, the command's, is the row's last public
     * change (listing-detail E07-S4 spec E07S4-D7). Nothing else writes the public data of the publication and its fees;
     * an image row is also inserted when its copy goes live and deleted when the copy starts to be removed
     * (listing-publish E06-S14 spec 5.3, 5.4).
     */
    private void writePublication(Listing listing, Instant publicChangedAt) {
        if (!listing.publicationWriteDue()) {
            return;
        }
        List<Object[]> deleted = resultRows(entityManager.createNativeQuery(DELETE_PUBLICATION)
                .setParameter(1, listing.id()).getResultList());
        long rowVersion = deleted.isEmpty() ? 0L : longOf(deleted.getFirst()[0]) + 1;
        Optional<ListingPublication> pending = listing.pendingPublication();
        if (pending.isEmpty()) {
            return;
        }
        ListingPublicationEntity row = mapper.toPublicationEntity(pending.get(), rowVersion, publicChangedAt);
        List<ListingPublicationFeeEntity> feeRows = mapper.toPublicationFeeEntities(pending.get());
        entityManager.persist(row);
        feeRows.forEach(entityManager::persist);
        entityManager.flush();
        entityManager.detach(row);
        feeRows.forEach(entityManager::detach);
        if (!deleted.isEmpty() && deleted.getFirst()[1] != null) {
            linkImagesAgain(listing, List.of(((String) deleted.getFirst()[1]).split(" ")));
        }
    }

    /**
     * listing-publish E06-S14 spec 5.5: the copies the replaced row showed stay public when they are still live and their
     * photo is in the new live revision and not marked, with the place, the cover and the caption of that revision. The
     * others leave the public answer here; their removal follows the put live's event.
     */
    private void linkImagesAgain(Listing listing, List<String> imageIds) {
        ListingRevision live = listing.revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.LIVE).findFirst()
                .orElseThrow(() -> new IllegalStateException("a publication shows a live revision"));
        entityManager.createNativeQuery(ListingPhotoCopySql.LINK_IMAGES)
                .setParameter("listingId", listing.id())
                .setParameter("revisionNo", live.revisionNo())
                .setParameter("imageIds", imageIds)
                .executeUpdate();
    }

    /**
     * Four statements, as {@link #findForPutLive} reads them (listing-publish E06-S9 spec E06S9-D5): the listing row, the
     * Draft, Pending review, Approved and Live revisions (at most three rows), their fee rows, the greatest number.
     */
    @Override
    public Optional<Listing> findForArchive(String listingId) {
        Optional<ListingEntity> found = listings.findById(listingId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ListingEntity row = found.get();
        entityManager.detach(row);
        // no revision is numbered below 1, so 0 selects the statuses only
        return Optional.of(loaded(row, ARCHIVE_STATUSES, 0));
    }

    /** E06S9-D4: one statement on the primary key. */
    @Override
    public Optional<ArchiveRecord> findArchive(String listingId) {
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(FIND_ARCHIVE)
                .setParameter("listingId", listingId).getResultList());
        return rows.stream().findFirst().map(row -> archiveOf(listingId, row, 0));
    }

    /** E06S9-D8: one statement on idx_listings_unit. */
    @Override
    public List<ListingRow> findUnarchivedOfUnit(String unitId) {
        return rowsOf(entityManager.createNativeQuery(UNARCHIVED_OF_UNIT).setParameter("unitId", unitId));
    }

    /** E06S9-D9: one statement on ix_listings_unarchived, the first page or the page after the cursor. */
    @Override
    public List<ListingRow> findUnarchivedAfter(String afterListingIdOrNull, int limit) {
        jakarta.persistence.Query query = afterListingIdOrNull == null
                ? entityManager.createNativeQuery(UNARCHIVED_FIRST)
                : entityManager.createNativeQuery(UNARCHIVED_NEXT).setParameter("after", afterListingIdOrNull);
        return rowsOf(query.setParameter("limit", limit));
    }

    /** listing-publish BR-12, E06S9-D10: one statement. */
    @Override
    public List<TakedownMark> findOpenTakedownMarks(String listingId) {
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(OPEN_MARKS)
                .setParameter("listingId", listingId).getResultList());
        return rows.stream()
                .map(row -> new TakedownMark((String) row[0], (String) row[1], ListingCode.of((String) row[2]),
                        TakedownReasonGroup.valueOf((String) row[3]), new StopNote((String) row[4]), (String) row[5],
                        instantOf(row[6])))
                .toList();
    }

    /** E06S9-D12: one statement, none for no id. */
    @Override
    @SuppressWarnings("unchecked")
    public Set<String> findMarkedListingIds(Collection<String> listingIds) {
        if (listingIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf((List<String>) entityManager.createNativeQuery(MARKED_IDS).setParameter("ids", listingIds)
                .getResultList());
    }

    /** E06S9-D12: one statement. */
    @Override
    public List<EarlierListing> findEarlierListings(String listingId, int limit) {
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(EARLIER_LISTINGS)
                .setParameter("listingId", listingId).setParameter("limit", limit).getResultList());
        return rows.stream()
                .map(row -> new EarlierListing(rowOf(row), row[9] == null ? null : archiveOf((String) row[0], row, 9)))
                .toList();
    }

    /** E06S9-D12: one statement, none for no id; a listing without a takedown is left out. */
    @Override
    public Map<String, List<TakedownEntry>> findTakedowns(Collection<String> listingIds, int perListing) {
        if (listingIds.isEmpty()) {
            return Map.of();
        }
        List<Object[]> rows = resultRows(entityManager.createNativeQuery(TAKEDOWNS)
                .setParameter("ids", listingIds).setParameter("perListing", perListing).getResultList());
        Map<String, List<TakedownEntry>> byListing = new HashMap<>();
        for (Object[] row : rows) {
            TakedownRecord takedown = new TakedownRecord((String) row[0], (String) row[1],
                    TakedownReasonGroup.valueOf((String) row[2]), new StopNote((String) row[3]), (String) row[4],
                    instantOf(row[5]), ListingState.valueOf((String) row[6]), (String) row[7], instantOf(row[8]),
                    row[9] == null ? null : new StopNote((String) row[9]));
            byListing.computeIfAbsent(takedown.listingId(), id -> new ArrayList<>())
                    .add(new TakedownEntry(takedown, (Boolean) row[10]));
        }
        Map<String, List<TakedownEntry>> answer = new HashMap<>();
        byListing.forEach((listingId, entries) -> answer.put(listingId, List.copyOf(entries)));
        return Map.copyOf(answer);
    }

    /** E06S9-D12: one statement on uq_listing_takedowns_open, the first page or the page before the cursor. */
    @Override
    public List<ListingRow> findOpenTakedownListings(String beforeListingIdOrNull, int limit) {
        jakarta.persistence.Query query = beforeListingIdOrNull == null
                ? entityManager.createNativeQuery(OPEN_TAKEDOWN_LISTINGS_FIRST)
                : entityManager.createNativeQuery(OPEN_TAKEDOWN_LISTINGS_NEXT).setParameter("before",
                beforeListingIdOrNull);
        return rowsOf(query.setParameter("limit", limit));
    }

    /**
     * listing-publish E06S16a-D4, D5: two statements, native SQL with bound parameters only. The candidates with each
     * condition of the criteria as its fixed fragment, combined with AND, below the cursor, in id descending order; then,
     * when any candidate has live terms, the fee rows of those live revisions. Each row is mapped by the column readers,
     * which fail closed on a type they do not know; no entity is loaded.
     */
    @Override
    public List<ListingListCandidate> findListCandidates(ListingListCriteria criteria, String beforeListingIdOrNull,
                                                         int limit) {
        List<String> conditions = new ArrayList<>();
        if (criteria.storedStateOrNull() != null) {
            conditions.add(LIST_STATE);
        }
        if (criteria.storedNotArchived()) {
            conditions.add(LIST_NOT_ARCHIVED);
        }
        if (criteria.withPublication()) {
            conditions.add(LIST_PUBLISHED);
        }
        if (criteria.withLiveRevision()) {
            conditions.add(LIST_LIVE);
        }
        if (criteria.notFreshBoundOrNull() != null) {
            conditions.add(LIST_NOT_FRESH);
        }
        if (criteria.confirmedOnOrBeforeOrNull() != null) {
            conditions.add(LIST_CONFIRMED_ON_OR_BEFORE);
        }
        if (criteria.takedownMarkedOrNull() != null) {
            conditions.add(criteria.takedownMarkedOrNull() ? LIST_MARKED : LIST_NOT_MARKED);
        }
        if (beforeListingIdOrNull != null) {
            conditions.add(LIST_BEFORE);
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        jakarta.persistence.Query query = entityManager.createNativeQuery(LIST_CANDIDATES + where + LIST_ORDER);
        if (criteria.storedStateOrNull() != null) {
            query.setParameter("state", criteria.storedStateOrNull().name());
        }
        if (criteria.notFreshBoundOrNull() != null) {
            query.setParameter("notFreshBound", criteria.notFreshBoundOrNull());
        }
        if (criteria.confirmedOnOrBeforeOrNull() != null) {
            query.setParameter("confirmedOnOrBefore", criteria.confirmedOnOrBeforeOrNull());
        }
        if (beforeListingIdOrNull != null) {
            query.setParameter("before", beforeListingIdOrNull);
        }
        return candidatesOf(resultRows(query.setParameter("limit", limit).getResultList()));
    }

    /**
     * listing-detail E07-S15b spec E07S15b-D7: the list's statement with one equality on the code
     * ({@code uq_listings_code}), bound; the same mapping as {@link #findListCandidates}.
     */
    @Override
    public Optional<ListingListCandidate> findListCandidateByCode(String code) {
        jakarta.persistence.Query query = entityManager.createNativeQuery(LIST_CANDIDATES + LIST_BY_CODE)
                .setParameter("code", code);
        return candidatesOf(resultRows(query.getResultList())).stream().findFirst();
    }

    /**
     * The candidates of the list statement's rows: when any has live terms, the fee rows of those live revisions in one
     * statement, then each row mapped by the column readers.
     */
    private List<ListingListCandidate> candidatesOf(List<Object[]> rows) {
        List<String> liveRevisionIds = rows.stream().filter(row -> row[12] != null && row[13] != null)
                .map(row -> (String) row[12]).toList();
        Map<String, List<RevisionTerms.Fee>> feesByRevision = liveRevisionIds.isEmpty() ? Map.of()
                : liveFeesOf(liveRevisionIds);
        return rows.stream()
                .map(row -> new ListingListCandidate(rowOf(row), new FreshnessSummary(dateOf(row[9]), (Boolean) row[10]),
                        liveTermsOf(row, feesByRevision), (Boolean) row[11]))
                .toList();
    }

    /** The fee rows of those live revisions, as a revision's terms' fees in fee number order; one statement. */
    private Map<String, List<RevisionTerms.Fee>> liveFeesOf(Collection<String> revisionIds) {
        List<Object[]> feeRows = resultRows(entityManager.createNativeQuery(LIVE_FEES)
                .setParameter("ids", revisionIds).getResultList());
        Map<String, List<RevisionTerms.Fee>> feesByRevision = new HashMap<>();
        for (Object[] fee : feeRows) {
            feesByRevision.computeIfAbsent((String) fee[0], id -> new ArrayList<>()).add(new RevisionTerms.Fee(
                    (String) fee[2], FeeBasis.valueOf((String) fee[3]), longOf(fee[4]),
                    fee[5] == null ? null : ChargeUnit.valueOf((String) fee[5])));
        }
        return feesByRevision;
    }

    /**
     * The live revision's terms from columns 13 to 21 of a list candidate, built as {@code ListingEntityMapper} builds a
     * revision's terms for {@link #findForPutLive}: none without a live revision or without a terms source; amounts in
     * whole VND; the revision's fees read, in fee number order. The fees are looked up only once the revision is known,
     * so a candidate without one never asks the map for a null key.
     */
    private static RevisionTerms liveTermsOf(Object[] row, Map<String, List<RevisionTerms.Fee>> feesByRevision) {
        if (row[12] == null || row[13] == null) {
            return null;
        }
        return new RevisionTerms(TermsSource.valueOf((String) row[13]), dateOf(row[14]), instantOf(row[15]),
                longOf(row[16]), new RevisionTerms.Deposit(row[17] == null ? null : DepositBasis.valueOf((String) row[17]),
                intOrNull(row[18]), longOf(row[19])), intOrNull(row[20]), intOrNull(row[21]),
                feesByRevision.getOrDefault((String) row[12], List.of()));
    }

    /**
     * listing-publish E06S16a-D6: one statement on idx_listing_history_listing, the first page or the page after the
     * cursor's row of that listing; an id that is no row of the listing gives no row.
     */
    @Override
    public List<ListingHistoryEntry> findHistory(String listingId, String afterEntryIdOrNull, int limit) {
        jakarta.persistence.Query query = afterEntryIdOrNull == null
                ? entityManager.createNativeQuery(HISTORY_SELECT + HISTORY_ORDER)
                : entityManager.createNativeQuery(HISTORY_SELECT + HISTORY_AFTER + HISTORY_ORDER)
                        .setParameter("after", afterEntryIdOrNull);
        List<Object[]> rows = resultRows(query.setParameter("listingId", listingId)
                .setParameter("limit", limit)
                .getResultList());
        return rows.stream()
                .map(row -> new ListingHistoryEntry((String) row[0], ListingHistoryAction.valueOf((String) row[1]),
                        intOrNull(row[2]), (String) row[3], instantOf(row[4])))
                .toList();
    }

    private List<ListingRow> rowsOf(jakarta.persistence.Query query) {
        List<Object[]> rows = resultRows(query.getResultList());
        return rows.stream().map(ListingRepositoryAdapter::rowOf).toList();
    }

    /** A listing row from the first nine columns of a native result, as {@link #ROW_COLUMNS} orders them. */
    private static ListingRow rowOf(Object[] row) {
        Long rowVersion = longOf(row[8]);
        return new ListingRow((String) row[0], ListingCode.of((String) row[1]), (String) row[2],
                TransactionType.valueOf((String) row[3]), (String) row[4], ListingState.valueOf((String) row[5]),
                (String) row[6], instantOf(row[7]), rowVersion == null ? 0L : rowVersion);
    }

    /** An archive record from five columns (group, note, actor, time, state before) from {@code offset}. */
    private static ArchiveRecord archiveOf(String listingId, Object[] row, int offset) {
        String note = (String) row[offset + 1];
        return new ArchiveRecord(listingId, ArchiveReasonGroup.valueOf((String) row[offset]),
                note == null ? null : new StopNote(note), (String) row[offset + 2], instantOf(row[offset + 3]),
                ListingState.valueOf((String) row[offset + 4]));
    }

    /**
     * listing-publish E06-S11 spec 5.4, E06-S13 spec 5.1: one statement over the revision's memberships not removed; a
     * row per live photo answers the counts, the cover and the captions of those whose bytes arrived, in the order they
     * were added.
     */
    @Override
    public DraftPhotos findDraftPhotos(String listingId, int revisionNo, Instant now) {
        List<ListingPhotoJpaRepository.DraftPhotoRow> live = photos.findDraftPhotos(listingId, revisionNo, now);
        if (live.isEmpty()) {
            return DraftPhotos.NONE;
        }
        int notReady = (int) live.stream()
                .filter(row -> PhotoStatus.valueOf(row.getStatus()) != PhotoStatus.READY)
                .count();
        boolean cover = live.stream().anyMatch(ListingPhotoJpaRepository.DraftPhotoRow::getCover);
        return new DraftPhotos(live.size(), notReady, cover, live.stream()
                .filter(row -> PhotoStatus.valueOf(row.getStatus()) != PhotoStatus.AWAITING_CONTENT
                        && row.getCaption() != null)
                .map(ListingPhotoJpaRepository.DraftPhotoRow::getCaption)
                .toList());
    }

    /** Whether the constraint of that name refused the write; the photo adapter asks it too. */
    static boolean violates(RuntimeException e, String constraintName) {
        Throwable current = e;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException violation
                    && constraintName.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
