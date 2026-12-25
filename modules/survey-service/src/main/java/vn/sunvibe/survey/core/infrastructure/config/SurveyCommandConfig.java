package vn.sunvibe.survey.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.sunvibe.survey.core.application.shared.common.SurveyCommandSettings;

/** The limit of the commands a person presses, for the application layer (SV-473). */
@Configuration(proxyBeanMethods = false)
public class SurveyCommandConfig {

    @Bean
    SurveyCommandSettings surveyCommandSettings(@Value("${app.survey.command.in-progress:6}") int inProgress) {
        return new SurveyCommandSettings(inProgress);
    }
}
