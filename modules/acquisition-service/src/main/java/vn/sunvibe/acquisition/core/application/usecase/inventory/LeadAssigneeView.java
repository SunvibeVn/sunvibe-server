package vn.sunvibe.acquisition.core.application.usecase.inventory;

/** A lead the viewer sees, with the staff member it is assigned to; null while nobody holds it. */
public record LeadAssigneeView(String assignedUserIdOrNull) {
}
