package vn.sunvibe.survey.core.application.usecase.checklist;

/** The user who made the visit of a submitted revision and the one who recorded it, as the submission froze them. */
public record SourceVisitorsView(String performedBy, String recordedBy) {
}
