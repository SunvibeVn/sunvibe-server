package vn.sunvibe.listing.core.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables the {@code @Scheduled} job of the listing module (the listing job of listing-publish E06-S7c spec E06S7c-D2)
 * here, so it does not rely on another module enabling scheduling; enabling it twice is harmless. No scheduler bean:
 * Boot's default scheduler stays (performance-concurrency rules).
 */
@Configuration
@EnableScheduling
public class ListingSchedulingConfig {
}
