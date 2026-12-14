package vn.sunvibe.listing.core.application.shared.external.survey;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;

/**
 * Port - survey's read 3, the visit date of a set of survey revisions (ADR-012 decision 2; listing-detail E07-S3 spec
 * E07S3-D7). Read-only, in the caller's transaction; an anonymous public read may call it, since the date is the only
 * survey value that may reach a public answer (ADR-012 decision 1). Every type here is a {@code java.*} value.
 */
public interface VisitDatePort {

    /** The most distinct revision ids one read takes, survey's own bound. */
    int MAX_REVISIONS = 250;

    /**
     * For each given revision whose checklist is PASSED and not marked for requalification, the date of its visit arrival
     * in Vietnam time; no entry for any other id. A failure propagates.
     *
     * @throws IllegalArgumentException more than {@link #MAX_REVISIONS} distinct ids, before any read
     */
    Map<String, LocalDate> visitDates(Collection<String> revisionIds);
}
