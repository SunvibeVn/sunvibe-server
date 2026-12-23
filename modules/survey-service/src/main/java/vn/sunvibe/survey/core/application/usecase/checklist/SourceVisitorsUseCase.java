package vn.sunvibe.survey.core.application.usecase.checklist;

import java.util.Collection;
import java.util.Map;

/**
 * Use Case - SourceVisitorsUseCase
 * <p>
 * Who made and who recorded the visit behind a set of submitted survey revisions (property-create paper-owner spec 5.2,
 * 7.5). It writes nothing and takes no lock.
 * <p>
 * Viewer-less (ADR-009; ViewerlessReadArchTest): only an adapter in {@code vn.sunvibe.integration} calls it, for the check
 * of a landlord by a caller whom property-service has already checked. Never over HTTP.
 */
public interface SourceVisitorsUseCase {

    /** The most distinct revision ids one call reads. */
    int MAX_REVISIONS = 250;

    /**
     * Every submitted revision, whatever its status or requalification mark now: an earlier survey still counts. Only
     * inside the caller's transaction (MANDATORY). One statement for up to {@link #MAX_REVISIONS} distinct ids, none for
     * an empty input.
     *
     * @param revisionIds the revision (checklist) ids; duplicates are read once
     * @return both users of each given revision that was submitted; no entry for a draft or an unknown one; unmodifiable
     * @throws IllegalArgumentException for more than {@link #MAX_REVISIONS} distinct ids, before any read, or for an id
     *                                  that is not a ULID
     */
    Map<String, SourceVisitorsView> visitors(Collection<String> revisionIds);
}
