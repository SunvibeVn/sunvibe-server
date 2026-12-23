package vn.sunvibe.property.core.application.shared.external.lead;

/** A lead the caller sees, with the staff member it is assigned to; null while nobody holds it. */
public record LeadVisibilityFacts(String assignedUserIdOrNull) {
}
