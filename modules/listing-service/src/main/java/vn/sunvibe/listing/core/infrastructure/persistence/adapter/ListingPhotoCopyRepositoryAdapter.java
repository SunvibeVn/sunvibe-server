package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoCopySql;
import vn.sunvibe.media.common.VariantKind;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Repository Implementation - the public copies of listing photos (listing-publish E06-S14 spec 5.2 to 5.7): native
 * statements in the caller's transaction. There is no entity, so a database that Hibernate makes has none of these tables;
 * {@link #anyNotGone} asks for them first.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoCopyRepositoryAdapter implements ListingPhotoCopyDomainRepository {

    private static final String TABLE_EXISTS = "SELECT EXISTS (SELECT 1 FROM information_schema.tables"
            + " WHERE table_schema = current_schema AND lower(table_name) = 'listing_photo_copies')";
    private static final String NEVER_LIVE_REMOVAL = " AND state = 'REMOVING' AND live_at IS NULL";
    private static final String LIVE_REMOVAL = " AND state = 'REMOVING' AND live_at IS NOT NULL";

    private final NamedParameterJdbcTemplate jdbc;

    /** Without Flyway the table is not there, and then nothing was ever recorded (E06S14-D23). */
    @Override
    public boolean anyNotGone() {
        return exists(TABLE_EXISTS, new MapSqlParameterSource())
                && exists("SELECT EXISTS (SELECT 1 FROM listing_photo_copies WHERE state <> 'GONE')",
                new MapSqlParameterSource());
    }

    @Override
    public boolean hasPhotoWork(String listingId) {
        return exists(ListingPhotoCopySql.PHOTO_WORK, listing(listingId));
    }

    @Override
    public Optional<Integer> findApprovedLiveRevisionNo(String listingId) {
        return jdbc.queryForList("SELECT r.revision_no FROM listing_revisions r"
                + " JOIN listing_revision_reviews v ON v.revision_id = r.id"
                + " WHERE r.listing_id = :listingId AND r.status = 'LIVE' AND v.outcome = 'APPROVED'",
                listing(listingId), Integer.class).stream().findFirst();
    }

    @Override
    public List<PhotoCopy> findNotGone(String listingId) {
        return copies(ListingPhotoCopySql.NOT_GONE, listing(listingId));
    }

    @Override
    public Set<String> findImageIdsWithRow(String listingId) {
        return Set.copyOf(jdbc.queryForList("SELECT image_id FROM listing_publication_photos"
                + " WHERE listing_id = :listingId", listing(listingId), String.class));
    }

    @Override
    public Set<String> findFailedPhotoIds(String listingId) {
        return Set.copyOf(jdbc.queryForList(ListingPhotoCopySql.FAILED_PHOTOS, listing(listingId), String.class));
    }

    @Override
    public void deleteImageRows(Collection<String> imageIds) {
        if (!imageIds.isEmpty()) {
            jdbc.update("DELETE FROM listing_publication_photos WHERE image_id IN (:imageIds)", images(imageIds));
        }
    }

    @Override
    public void insertAttempt(String imageId, String photoId, String listingId, int attemptNo, Instant dueAt,
                              Instant createdAt) {
        jdbc.update("INSERT INTO listing_photo_copies (image_id, photo_id, listing_id, state, attempt_no, due_at, created_at)"
                        + " VALUES (:imageId, :photoId, :listingId, 'COPYING', :attemptNo, :dueAt, :createdAt)",
                image(imageId).addValue("photoId", photoId).addValue("listingId", listingId)
                        .addValue("attemptNo", attemptNo).addValue("dueAt", time(dueAt))
                        .addValue("createdAt", time(createdAt)));
    }

    @Override
    public boolean beginRemoval(PhotoCopy copy, Instant now, PhotoCopyErrorCode codeOrNull) {
        return jdbc.update("UPDATE listing_photo_copies SET state = 'REMOVING', removing_at = :now,"
                        + " pass_due_at = CASE WHEN live_at IS NULL THEN :now END,"
                        + " last_error_code = COALESCE(:code, last_error_code)"
                        + " WHERE image_id = :imageId AND state = :state AND state IN ('COPYING', 'LIVE')"
                        + " AND lease_token IS NOT DISTINCT FROM :token",
                image(copy.imageId()).addValue("now", time(now)).addValue("state", copy.state().name())
                        .addValue("token", copy.leaseTokenOrNull(), Types.CHAR)
                        .addValue("code", codeOrNull == null ? null : codeOrNull.name(), Types.VARCHAR)) == 1;
    }

    @Override
    public Optional<PhotoCopy> claimDue(String token, Instant now, Instant until) {
        return copies(ListingPhotoCopySql.CLAIM, new MapSqlParameterSource("token", token).addValue("now", time(now))
                .addValue("until", time(until))).stream().findFirst();
    }

    @Override
    public List<Source> findSources(String photoId) {
        return jdbc.query("SELECT variant, attempt, size_bytes, sha256 FROM listing_photo_variants"
                        + " WHERE photo_id = :photoId AND variant IN ('PREVIEW', 'THUMBNAIL') ORDER BY variant",
                new MapSqlParameterSource("photoId", photoId),
                (row, number) -> new Source(VariantKind.valueOf(row.getString("variant")), row.getInt("attempt"),
                        row.getLong("size_bytes"), row.getString("sha256")));
    }

    @Override
    public boolean putLive(String imageId, String token, Instant now) {
        return jdbc.update("UPDATE listing_photo_copies SET state = 'LIVE', live_at = :now WHERE image_id = :imageId"
                        + " AND state = 'COPYING' AND lease_token = :token AND lease_until > :now",
                image(imageId).addValue("token", token).addValue("now", time(now))) == 1;
    }

    @Override
    public int linkImages(String listingId, int revisionNo, Collection<String> imageIds) {
        return imageIds.isEmpty() ? 0 : jdbc.update(ListingPhotoCopySql.LINK_IMAGES,
                images(imageIds).addValue("listingId", listingId).addValue("revisionNo", revisionNo));
    }

    /** A photo that an operator cleared and that failed again before the clearing was seen keeps the later cause. */
    @Override
    public void recordFailure(String photoId, String listingId, PhotoCopyErrorCode code, int attempts, Instant at) {
        jdbc.update("INSERT INTO listing_photo_copy_failures (photo_id, listing_id, code, attempts, failed_at)"
                        + " VALUES (:photoId, :listingId, :code, :attempts, :at)"
                        + " ON CONFLICT (photo_id) DO UPDATE SET code = excluded.code, attempts = excluded.attempts,"
                        + " failed_at = excluded.failed_at",
                listing(listingId).addValue("photoId", photoId).addValue("code", code.name())
                        .addValue("attempts", attempts).addValue("at", time(at)));
    }

    @Override
    public List<PhotoCopy> findLapsed(Instant now, int limit) {
        return copies("SELECT * FROM listing_photo_copies WHERE state = 'COPYING' AND lease_until <= :now"
                + " ORDER BY lease_until, image_id LIMIT :limit", due(now, limit));
    }

    @Override
    public List<PhotoCopy> findDuePasses(Instant now, int limit) {
        return copies(ListingPhotoCopySql.DUE_PASSES, due(now, limit));
    }

    @Override
    public boolean recordFirstPass(String imageId, Instant at, Instant secondDueAt) {
        return jdbc.update("UPDATE listing_photo_copies SET first_pass_at = :at, pass_due_at = :dueAt"
                        + " WHERE image_id = :imageId" + NEVER_LIVE_REMOVAL + " AND first_pass_at IS NULL",
                image(imageId).addValue("at", time(at)).addValue("dueAt", time(secondDueAt))) == 1;
    }

    @Override
    public boolean closeAbandoned(String imageId, Instant at) {
        return jdbc.update("UPDATE listing_photo_copies SET state = 'GONE', gone_at = :at, pass_due_at = NULL"
                        + " WHERE image_id = :imageId" + NEVER_LIVE_REMOVAL + " AND first_pass_at IS NOT NULL",
                image(imageId).addValue("at", time(at))) == 1;
    }

    @Override
    public void postponePass(String imageId, Instant dueAt, PhotoCopyErrorCode code) {
        jdbc.update("UPDATE listing_photo_copies SET pass_due_at = :dueAt, last_error_code = :code,"
                        + " removal_failures = removal_failures + 1 WHERE image_id = :imageId" + NEVER_LIVE_REMOVAL,
                image(imageId).addValue("dueAt", time(dueAt)).addValue("code", code.name()));
    }

    @Override
    public List<PhotoCopy> findLiveRemovals(String listingId, int limit) {
        return copies(ListingPhotoCopySql.LIVE_REMOVALS, listing(listingId).addValue("limit", limit));
    }

    @Override
    public boolean hasLiveRemovals(String listingId) {
        return exists("SELECT EXISTS (SELECT 1 FROM listing_photo_copies WHERE listing_id = :listingId" + LIVE_REMOVAL
                + ")", listing(listingId));
    }

    @Override
    public int markGone(Collection<String> imageIds, Instant at) {
        return imageIds.isEmpty() ? 0 : jdbc.update("UPDATE listing_photo_copies SET state = 'GONE', gone_at = :at"
                + " WHERE image_id IN (:imageIds)" + LIVE_REMOVAL, images(imageIds).addValue("at", time(at)));
    }

    @Override
    public void recordRemovalFailure(Collection<String> imageIds, PhotoCopyErrorCode code) {
        if (!imageIds.isEmpty()) {
            jdbc.update("UPDATE listing_photo_copies SET removal_failures = removal_failures + 1, last_error_code = :code"
                    + " WHERE image_id IN (:imageIds)" + LIVE_REMOVAL, images(imageIds).addValue("code", code.name()));
        }
    }

    @Override
    public List<PhotoCopy> findByImageIds(Collection<String> imageIds) {
        return imageIds.isEmpty() ? List.of()
                : copies("SELECT * FROM listing_photo_copies WHERE image_id IN (:imageIds)", images(imageIds));
    }

    @Override
    public List<String> findListingsWithActiveCopies(String afterListingIdOrNull, int limit) {
        return jdbc.queryForList("SELECT DISTINCT listing_id FROM listing_photo_copies"
                        + " WHERE state IN ('COPYING', 'LIVE') AND listing_id > :after ORDER BY listing_id LIMIT :limit",
                new MapSqlParameterSource("after", afterListingIdOrNull == null ? "" : afterListingIdOrNull)
                        .addValue("limit", limit), String.class);
    }

    @Override
    public List<PublicPhotoRow> findPublicPhotos(String listingId) {
        return jdbc.query(ListingPhotoCopySql.PUBLIC_PHOTOS, listing(listingId),
                (row, number) -> new PublicPhotoRow(row.getString("image_id"), row.getInt("position"),
                        row.getBoolean("is_cover"), SpaceLabel.valueOf(row.getString("space_label")),
                        row.getString("caption"), row.getObject("captured_on", LocalDate.class),
                        row.getInt("preview_width"), row.getInt("preview_height"), row.getInt("thumbnail_width"),
                        row.getInt("thumbnail_height")));
    }

    private boolean exists(String sql, MapSqlParameterSource parameters) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, parameters, Boolean.class));
    }

    private List<PhotoCopy> copies(String sql, MapSqlParameterSource parameters) {
        return jdbc.query(sql, parameters, (row, number) -> copy(row));
    }

    private static PhotoCopy copy(ResultSet row) throws SQLException {
        return new PhotoCopy(row.getString("image_id"), row.getString("photo_id"), row.getString("listing_id"),
                PhotoCopyState.valueOf(row.getString("state")), row.getInt("attempt_no"), instantOrNull(row, "due_at"),
                row.getString("lease_token"), instantOrNull(row, "lease_until"), instantOrNull(row, "live_at"),
                instantOrNull(row, "removing_at"), instantOrNull(row, "first_pass_at"), row.getInt("removal_failures"));
    }

    private static MapSqlParameterSource listing(String listingId) {
        return new MapSqlParameterSource("listingId", listingId);
    }

    private static MapSqlParameterSource image(String imageId) {
        return new MapSqlParameterSource("imageId", imageId);
    }

    private static MapSqlParameterSource images(Collection<String> imageIds) {
        return new MapSqlParameterSource("imageIds", imageIds);
    }

    private static MapSqlParameterSource due(Instant now, int limit) {
        return new MapSqlParameterSource("now", time(now)).addValue("limit", limit);
    }

    private static OffsetDateTime time(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instantOrNull(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
