package vn.sunvibe.property.core.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables the {@code @Scheduled} job of the property module (the nightly clean-up of the landlords' data) here, so it does not
 * rely on another module enabling scheduling; enabling it twice is harmless.
 */
@Configuration
@EnableScheduling
public class PropertySchedulingConfig {
}
