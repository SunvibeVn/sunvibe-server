package vn.sunvibe.survey.core.application.usecase.media;

/**
 * Use Case - SurveyPhotoContentUseCase
 * <p>
 * Whether a file is a survey photo (ADR-013 decision 1: survey photos never become listing photos; listing-publish E06-S12
 * spec 5.7). It answers yes or no and nothing else: which photo, lead, checklist or person it is stays inside survey. It
 * writes nothing.
 * <p>
 * Viewer-less. Called only through an adapter in {@code vn.sunvibe.integration} that never exposes it over HTTP, by an
 * operation that has already checked its caller (ADR-009; ViewerlessReadArchTest). Read-only; no lock.
 */
public interface SurveyPhotoContentUseCase {

    /**
     * Only inside the caller's transaction (MANDATORY), so the read sees what the caller's statements see. One statement.
     *
     * @param sha256 the file's SHA-256, 64 lower-case hex characters
     * @return whether it is the source or a processed copy of a survey photo whose bytes arrived, whatever its status now
     * @throws IllegalArgumentException for anything else than such a hash, before any read
     */
    boolean existsWithContent(String sha256);
}
