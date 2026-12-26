package vn.sunvibe.survey.core.application.shared.checklist;

import vn.sunvibe.survey.core.application.shared.common.SurveyCommandSettings;

/**
 * The group saves of one user on this instance (SV-444): how many they have at once and get back over a minute, and how
 * many may be in progress at the same time. Only the second one keeps connections for the others, so only it has an upper
 * bound (SV-488).
 */
public record ChecklistSaveSettings(int perMinute, int inProgress) {

    public ChecklistSaveSettings {
        if (perMinute < 1) {
            throw new IllegalArgumentException("app.survey.checklist.saves-per-minute is at least 1.");
        }
        if (inProgress < 1 || inProgress > SurveyCommandSettings.MOST_IN_PROGRESS) {
            throw new IllegalArgumentException("app.survey.checklist.saves-in-progress is 1 to "
                    + SurveyCommandSettings.MOST_IN_PROGRESS + ".");
        }
    }
}
