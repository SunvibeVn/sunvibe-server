package vn.sunvibe.auth.core.infrastructure.email;

import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;

/**
 * The words of the notices of new work (acquisition-owner-lead-queue-ui DS-D10): a number, request codes and one link to a
 * list that asks for a sign-in; nothing about an owner or a property.
 */
record StaffNoticeText(String subject, String body) {

    static StaffNoticeText of(StaffNoticeKind kind, StaffNoticeDetail detail, String frontendBaseUrl) {
        int count = detail.count();
        String codes = codes(detail);
        return switch (kind) {
            case LEAD_ASSIGNED -> new StaffNoticeText("New leads for you",
                    "You have " + count + " new lead(s) in 43space: " + codes + ". Open your leads: " + frontendBaseUrl
                            + "/workspace/owner-leads?scope=mine");
            case SURVEY_REVIEW_WAITING -> new StaffNoticeText("Surveys waiting for review",
                    count + " survey(s) in 43space wait for a review, leads " + codes + ". Open them: " + frontendBaseUrl
                            + "/workspace/surveys?scope=all&tab=reviews");
            case LEAD_UNASSIGNED -> new StaffNoticeText("New leads to assign",
                    count + " new lead(s) in 43space have no assignee: " + codes + ". Open them: " + frontendBaseUrl
                            + "/workspace/owner-leads?scope=all&status=NEW");
        };
    }

    @Override
    public String toString() {
        return "StaffNoticeText[subject=" + subject + "]";
    }

    private static String codes(StaffNoticeDetail detail) {
        String listed = String.join(", ", detail.codes());
        int more = detail.count() - detail.codes().size();
        return more > 0 ? listed + " and " + more + " more" : listed;
    }
}
