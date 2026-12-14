package vn.sunvibe.listing.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.shared.ListingReportSettings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The report settings read at start-up (listing-detail E07-S2 spec E07S2-D2, D13; E07-S3 spec E07S3-D1): the company
 * channel trimmed, blank as none, at most 40 UTF-16 units without any ISO control character, else the start-up stops
 * with a message naming the property and never the value; {@code settingsOf} keeps the switch it is given, and the bean
 * always builds it off.
 */
class ListingReportConfigTest {

    @Test
    void settings_blankChannel_null() {
        assertNull(ListingReportConfig.settingsOf(true, "").companyChannelOrNull());
        assertNull(ListingReportConfig.settingsOf(true, "   ").companyChannelOrNull());
        assertNull(ListingReportConfig.settingsOf(true, null).companyChannelOrNull());
    }

    @Test
    void settings_paddedChannel_trimmed() {
        assertEquals("1900 0000", ListingReportConfig.settingsOf(true, " 1900 0000 ").companyChannelOrNull());
    }

    @Test
    void settings_fortyUnits_taken() {
        assertEquals("1".repeat(40), ListingReportConfig.settingsOf(true, "1".repeat(40)).companyChannelOrNull());
    }

    @Test
    void settings_fortyOneUnitsOrControl_startupRefusedNamingPropertyOnly() {
        for (String bad : new String[] {"1".repeat(41), "1900\n0000", "1900\u00850000"}) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> ListingReportConfig.settingsOf(true, bad));

            assertTrue(refused.getMessage().contains("app.listing.company-channel.value"));
            assertFalse(refused.getMessage().contains(bad));
            assertFalse(refused.getMessage().contains("1900"));
        }
    }

    @Test
    void settingsOf_switch_keptAsGiven() {
        assertEquals(new ListingReportSettings(true, null), ListingReportConfig.settingsOf(true, ""));
        assertEquals(new ListingReportSettings(false, null), ListingReportConfig.settingsOf(false, ""));
    }

    /** E07S3-D1: the bean reads no switch; the report is off in every environment and the channel is kept. */
    @Test
    void listingReportSettings_bean_alwaysOff() {
        ListingReportSettings settings = new ListingReportConfig().listingReportSettings(" 1900 0000 ");

        assertEquals(new ListingReportSettings(false, "1900 0000"), settings);
    }
}
