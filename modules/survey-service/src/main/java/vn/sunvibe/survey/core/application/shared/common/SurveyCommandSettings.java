package vn.sunvibe.survey.core.application.shared.common;

/** How many of the commands that one user presses may be in progress at the same time on this instance (SV-473). */
public record SurveyCommandSettings(int inProgress) {

    /**
     * The most that this number, the checklist saves in progress or the photo starts in progress of one user may be set to
     * (SV-488): half of the 20 connections of an instance ({@code spring.datasource.hikari.maximum-pool-size}). Each is
     * checked on its own; that their sum leaves connections to the others is for the one who sets them.
     */
    public static final int MOST_IN_PROGRESS = 10;

    public SurveyCommandSettings {
        if (inProgress < 1 || inProgress > MOST_IN_PROGRESS) {
            throw new IllegalArgumentException("app.survey.command.in-progress is 1 to " + MOST_IN_PROGRESS + ".");
        }
    }
}
