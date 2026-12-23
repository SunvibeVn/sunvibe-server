package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoHealthSql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * Repository Implementation - the health row of the photo intake (listing-publish E06-S13 spec 5.5): native statements in
 * the caller's transaction. Its one row comes with the migration that makes the table.
 */
@Service
@RequiredArgsConstructor
public class PhotoIntakeHealthAdapter implements PhotoIntakeHealthDomainRepository {

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public PhotoIntakeHealth read() {
        return jdbc.queryForObject(ListingPhotoHealthSql.READ, new MapSqlParameterSource(),
                (row, number) -> new PhotoIntakeHealth(row.getLong("failure_seq"), instantOrNull(row, "last_failure_at"),
                        instantOrNull(row, "last_sweep_ok_at"), instantOrNull(row, "last_probe_ok_at"),
                        instantOrNull(row, "last_worker_beat_at"), instantOrNull(row, "intake_paused_since"),
                        reasonOrNull(row)));
    }

    @Override
    public void recordFailure(Instant now) {
        jdbc.update(ListingPhotoHealthSql.RECORD_FAILURE, at(now));
    }

    @Override
    public Optional<PhotoPauseReason> pause(PhotoPauseReason reason, Instant now) {
        List<PhotoPauseReason> before = jdbc.query(ListingPhotoHealthSql.PAUSE, at(now).addValue("reason", reason.name()),
                (row, number) -> reasonOrNull(row));
        return Optional.ofNullable(before.getFirst());
    }

    @Override
    public void recordProbePassed(Instant now) {
        jdbc.update(ListingPhotoHealthSql.RECORD_PROBE_PASSED, at(now));
    }

    @Override
    public void recordBeat(Instant now) {
        jdbc.update(ListingPhotoHealthSql.RECORD_BEAT, at(now));
    }

    @Override
    public boolean finishSweep(long failureSeqAtStart, boolean clean, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject(ListingPhotoHealthSql.FINISH_SWEEP,
                at(now).addValue("failureSeqAtStart", failureSeqAtStart).addValue("clean", clean), Boolean.class));
    }

    private static MapSqlParameterSource at(Instant now) {
        return new MapSqlParameterSource("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    private static PhotoPauseReason reasonOrNull(ResultSet row) throws SQLException {
        String reason = row.getString("pause_reason");
        return reason == null ? null : PhotoPauseReason.valueOf(reason);
    }

    private static Instant instantOrNull(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
