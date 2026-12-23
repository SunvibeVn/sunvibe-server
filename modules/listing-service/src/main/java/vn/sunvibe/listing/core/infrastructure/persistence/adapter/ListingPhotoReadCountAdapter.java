package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoReadCountSql;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Repository Implementation - the hourly counts of opened photo images (listing-publish E06-S13 spec 5.4): native
 * statements in the caller's transaction, whose row count is the answer.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoReadCountAdapter implements ListingPhotoReadCountDomainRepository {

    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public boolean count(String userId, String kind, Instant hourStart, int limit) {
        return jdbc.update(ListingPhotoReadCountSql.COUNT, of(userId, kind, hourStart).addValue("limit", limit)) == 1;
    }

    @Override
    public boolean markRefused(String userId, String kind, Instant hourStart, Instant now) {
        return jdbc.update(ListingPhotoReadCountSql.MARK_REFUSED, of(userId, kind, hourStart).addValue("now", time(now)))
                == 1;
    }

    @Override
    public int purgeBefore(Instant hourStart) {
        return jdbc.update(ListingPhotoReadCountSql.PURGE_BEFORE,
                new MapSqlParameterSource("hourStart", time(hourStart)));
    }

    private static MapSqlParameterSource of(String userId, String kind, Instant hourStart) {
        return new MapSqlParameterSource("userId", userId).addValue("kind", kind)
                .addValue("hourStart", time(hourStart));
    }

    private static OffsetDateTime time(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
