package vn.sunvibe.acquisition.core.domain.repository;

/** The assignee of one lead as stored; null while nobody holds it. */
public record LeadAssigneeRow(String assignedUserIdOrNull) {
}
