package vn.sunvibe.property.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;
import vn.sunvibe.property.core.infrastructure.scheduling.LandlordPartyCleanupJob;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The property module schedules its job itself, whatever the other modules configure. */
class PropertySchedulingConfigTest {

    private static List<String> tasks(Map<String, Object> settings) {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
            context.registerBean(LandlordPartyCleanupUseCase.class,
                    () -> () -> new LandlordPartyCleanupUseCase.Result(0, 0, 0, 0, 0, 0, false));
            context.register(PropertySchedulingConfig.class, LandlordPartyCleanupJob.class);
            context.refresh();
            return context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .flatMap(holder -> holder.getScheduledTasks().stream()).map(ScheduledTask::toString).toList();
        }
    }

    /** property-create paper-owner spec 4.2: also without a setting, and it asks for no switch. */
    @Test
    void context_registersTheLandlordCleanup() {
        assertEquals(List.of(LandlordPartyCleanupJob.class.getName() + ".cleanUp"), tasks(Map.of()));
    }

    @Test
    void cron_dash_registersNothing() {
        assertEquals(List.of(), tasks(Map.of("app.property.intake.landlord-cleanup.cron", "-")));
    }
}
