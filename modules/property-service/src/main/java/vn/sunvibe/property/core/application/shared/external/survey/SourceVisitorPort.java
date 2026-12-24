package vn.sunvibe.property.core.application.shared.external.survey;

import java.util.Map;
import java.util.Set;

/**
 * Who made and who recorded the survey visit behind a set of revisions, owned by survey-service; the adapter lives in the
 * app module (ADR-009). Whoever did either may not check the landlord of that lead (property-create BR-26).
 */
public interface SourceVisitorPort {

    /** The most distinct revision ids one call reads; a caller with more splits its set. */
    int MAX_REVISIONS = 250;

    /**
     * Who made and who recorded the visit, per revision. A revision that is absent has no answer: the check is refused.
     * Only inside the caller's transaction: without one it throws, also for the first look before the locks
     * (property-create paper-owner spec 6.2). A failing read reaches the caller as its exception.
     *
     * @throws IllegalArgumentException for more than {@link #MAX_REVISIONS} distinct ids or an id that is not a ULID
     */
    Map<String, SourceVisitorFacts> visitors(Set<String> revisionIds);
}
