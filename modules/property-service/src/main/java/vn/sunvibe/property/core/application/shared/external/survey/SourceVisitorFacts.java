package vn.sunvibe.property.core.application.shared.external.survey;

/** The user who made the survey visit of a revision and the one who recorded it, often the same. */
public record SourceVisitorFacts(String performedBy, String recordedBy) {
}
