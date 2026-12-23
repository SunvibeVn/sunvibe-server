package vn.sunvibe.survey.core.application.shared.checklist;

/**
 * The group saves of one user on this instance (SV-444): how many they have at once and get back over a minute, and how
 * many may be in progress at the same time.
 */
public record ChecklistSaveSettings(int perMinute, int inProgress) {

    public ChecklistSaveSettings {
        if (perMinute < 1 || inProgress < 1) {
            throw new IllegalArgumentException("app.survey.checklist.saves-per-minute and saves-in-progress are at least"
                    + " 1.");
        }
    }
}
