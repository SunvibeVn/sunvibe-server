package vn.sunvibe.survey.core.infrastructure.persistence.adapter.media;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.sunvibe.survey.core.domain.repository.media.SurveyPhotoContentRepository;
import vn.sunvibe.survey.core.infrastructure.persistence.support.MediaSql;

/** Adapter - the files of the survey photos by their hash (listing-publish E06-S12 spec 5.7), in one statement. */
@Repository
public class SurveyPhotoContentRepositoryAdapter implements SurveyPhotoContentRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public SurveyPhotoContentRepositoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean existsWithContent(String sha256) {
        return Boolean.TRUE.equals(jdbc.queryForObject(MediaSql.EXISTS_WITH_CONTENT,
                new MapSqlParameterSource("sha256", sha256), Boolean.class));
    }
}
