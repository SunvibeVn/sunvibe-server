package vn.sunvibe.survey.core.application.shared.checklist;

/** How many group saves one user has at once and gets back over a minute (SV-444), on this instance. */
public record ChecklistSaveSettings(int perMinute) {

    public ChecklistSaveSettings {
        if (perMinute < 1) {
            throw new IllegalArgumentException("app.survey.checklist.saves-per-minute is at least 1.");
        }
    }
}
