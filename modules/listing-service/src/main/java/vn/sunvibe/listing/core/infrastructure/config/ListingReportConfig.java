package vn.sunvibe.listing.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.sunvibe.listing.core.application.shared.ListingReportSettings;

/**
 * The settings of the listing report (listing-detail E07-S2 spec E07S2-D2, D13), read and checked once at start-up.
 * The report follows the public read switch {@code app.listing.public-read.enabled}. The company channel
 * {@code app.listing.company-channel.value} is the owner's value: trimmed, blank meaning none, at most 40 UTF-16 units and
 * without any ISO control character, else the start-up stops with a message that names the property and never the
 * value.
 */
@Configuration
public class ListingReportConfig {

    /** The longest company channel, in UTF-16 units. */
    static final int MAX_CHANNEL_LENGTH = 40;

    private static final String BAD_CHANNEL =
            "app.listing.company-channel.value must be at most 40 characters without control characters";

    @Bean
    ListingReportSettings listingReportSettings(@Value("${app.listing.public-read.enabled:false}") boolean reportsOn,
                                                @Value("${app.listing.company-channel.value:}") String channel) {
        return settingsOf(reportsOn, channel);
    }

    /** The settings of the switch and the configured channel; a channel that breaks its bounds is refused. */
    static ListingReportSettings settingsOf(boolean reportsOn, String channel) {
        String trimmed = channel == null ? "" : channel.strip();
        if (trimmed.length() > MAX_CHANNEL_LENGTH || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalStateException(BAD_CHANNEL);
        }
        return new ListingReportSettings(reportsOn, trimmed.isEmpty() ? null : trimmed);
    }
}
