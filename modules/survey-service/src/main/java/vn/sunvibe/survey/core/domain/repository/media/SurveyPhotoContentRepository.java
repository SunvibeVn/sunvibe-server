package vn.sunvibe.survey.core.domain.repository.media;

/** Repository interface - the files of the survey photos by their hash (listing-publish E06-S12 spec 5.7). */
public interface SurveyPhotoContentRepository {

    /**
     * Whether the hash is the source of a photo whose bytes arrived, whatever its status now, or one of its processed
     * copies. A hash that was only declared for an upload belongs to no file.
     */
    boolean existsWithContent(String sha256);
}
