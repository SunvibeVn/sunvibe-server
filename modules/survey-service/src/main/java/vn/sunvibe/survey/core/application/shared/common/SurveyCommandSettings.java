package vn.sunvibe.survey.core.application.shared.common;

/** How many of the commands that one user presses may be in progress at the same time on this instance (SV-473). */
public record SurveyCommandSettings(int inProgress) {

    public SurveyCommandSettings {
        if (inProgress < 1) {
            throw new IllegalArgumentException("app.survey.command.in-progress is at least 1.");
        }
    }
}
