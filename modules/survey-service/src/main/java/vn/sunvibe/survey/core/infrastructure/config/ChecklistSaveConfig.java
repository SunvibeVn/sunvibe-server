package vn.sunvibe.survey.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.sunvibe.survey.core.application.shared.checklist.ChecklistSaveSettings;

/** The limits of the checklist group saves for the application layer (SV-444). */
@Configuration(proxyBeanMethods = false)
public class ChecklistSaveConfig {

    @Bean
    ChecklistSaveSettings checklistSaveSettings(@Value("${app.survey.checklist.saves-per-minute:60}") int perMinute,
            @Value("${app.survey.checklist.saves-in-progress:4}") int inProgress) {
        return new ChecklistSaveSettings(perMinute, inProgress);
    }
}
