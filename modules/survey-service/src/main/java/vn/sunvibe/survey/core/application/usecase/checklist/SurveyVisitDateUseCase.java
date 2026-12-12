package vn.sunvibe.survey.core.application.usecase.checklist;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;

/**
 * Use Case - SurveyVisitDateUseCase
 * <p>
 * Read 3 of ADR-012 decision 2 (listing-detail E07-S3 spec E07S3-D6): the visit date of a set of survey revisions, the
 * only survey value that may reach a public answer (ADR-012 decision 1). A revision is dated only when its checklist is
 * PASSED and not marked for requalification, as {@link SurveyIntakeSourceUseCase#currentSource} reads a PASSED revision;
 * a marked revision keeps the status PASSED but gets no date. It writes nothing.
 * <p>
 * Viewer-less. Called only through an adapter in {@code vn.sunvibe.integration} that never exposes it over HTTP, by an
 * operation that has already checked its caller or by an anonymous read that shows only the date (ADR-009; ADR-012
 * decision 2; ViewerlessReadArchTest). Read-only; no lock.
 */
public interface SurveyVisitDateUseCase {

    /** The most distinct revision ids one call reads. */
    int MAX_REVISIONS = 250;

    /**
     * Only inside the caller's transaction (MANDATORY), so the read sees the caller's state of the records. One statement
     * for up to {@link #MAX_REVISIONS} distinct ids, none for an empty input.
     *
     * @param revisionIds the revision (checklist) ids; duplicates are read once
     * @return for each given revision whose checklist is PASSED and not marked, the date of its visit arrival in Vietnam
     *         time; no entry for an unknown, not PASSED or marked revision; unmodifiable
     * @throws IllegalArgumentException for more than {@link #MAX_REVISIONS} distinct ids, before any read, or for an id
     *                                  that is not a ULID
     */
    Map<String, LocalDate> visitDates(Collection<String> revisionIds);
}
