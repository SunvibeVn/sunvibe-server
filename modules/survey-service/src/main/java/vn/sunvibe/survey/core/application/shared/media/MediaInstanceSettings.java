package vn.sunvibe.survey.core.application.shared.media;

import vn.sunvibe.survey.core.application.shared.common.SurveyCommandSettings;

/**
 * This instance's survey-media settings the intake needs (plan PD-12, survey-media spec A-3): its id in body slot rows and error
 * logs, how many content bodies one user sends at once ({@code app.survey.media.bodies.per-user}, across instances) and
 * how many this instance reads at once ({@code bodies.per-instance}), and how many photo records and starts of uploads
 * one user has in progress on this instance ({@code starts-in-progress}, SV-473).
 */
public record MediaInstanceSettings(String instanceId, int bodiesPerUser, int bodiesPerInstance, int startsPerUser) {

    public MediaInstanceSettings {
        if (instanceId == null || instanceId.isBlank() || bodiesPerUser < 1 || bodiesPerInstance < 1) {
            throw new IllegalArgumentException(
                    "An instance has an id and room for at least one body per user, and one body in all.");
        }
        if (startsPerUser < 1 || startsPerUser > SurveyCommandSettings.MOST_IN_PROGRESS) {
            throw new IllegalArgumentException("app.survey.media.starts-in-progress is 1 to "
                    + SurveyCommandSettings.MOST_IN_PROGRESS + ".");
        }
    }
}
