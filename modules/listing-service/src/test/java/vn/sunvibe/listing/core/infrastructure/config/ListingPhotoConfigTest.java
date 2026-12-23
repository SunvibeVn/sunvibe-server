package vn.sunvibe.listing.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.S3ClientSettings;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The listing photo settings read at start-up (listing-publish E06-S11 spec 5.6, E06S11-P11): off by default, and every
 * configuration that would open uploads without a store, keep a local or plain-http store outside dev, test and lan, or
 * share a bucket, a key or a local root with the survey photos stops the start-up. Each case starts the real
 * {@link ListingPhotoConfig} from property texts, so the property names are held too; a refusal names the property and
 * never the value.
 */
class ListingPhotoConfigTest {

    private static final String LISTING = "app.listing.media.";
    private static final String SURVEY = "app.survey.media.";
    private static final List<String> NON_PRODUCTION = List.of("dev", "test", "lan");

    @TempDir
    Path temp;

    @Test
    void settingsOf_defaults_uploadsOffStoreNone() {
        ListingPhotoSettings settings = settings(Map.of(), "prod");

        assertFalse(settings.uploadEnabled());
        assertEquals(StoreKind.NONE, settings.store());
        assertNull(settings.localRootOrNull());
        assertNull(settings.spoolDirOrNull());
        assertEquals(new ListingPhotoSettings.S3(null, "auto", null, null, null, null), settings.s3());
        assertEquals(16, settings.bodiesPerInstance());
        assertEquals(Duration.ofMinutes(10), ListingPhotoSettings.BODY_TIME);
    }

    /** E06-S13 spec 5.6: a stop for an incident, so staff see photos unless somebody turns it off. */
    @Test
    void settingsOf_servingEnabled_onUnlessTurnedOff() {
        assertTrue(settings(Map.of(), "prod").servingEnabled());
        assertFalse(settings(Map.of(LISTING + "serving-enabled", "false"), "prod").servingEnabled());
    }

    /** One store port and one spool port, and no store of its own type: survey injects that type (spec 5.6). */
    @Test
    void context_beans_storeAndSpoolPortsButNoObjectStoreBean() {
        try (AnnotationConfigApplicationContext context = start(local(), "dev")) {
            assertNotNull(context.getBean(ListingPhotoStorePort.class));
            assertNotNull(context.getBean(PhotoBodySpoolPort.class));
            assertEquals(0, context.getBeanNamesForType(MediaObjectStore.class).length);
        }
    }

    @Test
    void settingsOf_localOutsideDevTestLan_refused() {
        for (String profile : NON_PRODUCTION) {
            assertEquals(StoreKind.LOCAL, settings(local(), profile).store());
        }
        assertEquals(StoreKind.LOCAL, settings(local(), "dev", "lan").store());

        assertRefused(local(), LISTING + "store");
        assertRefused(local(), LISTING + "store", "prod");
        assertRefused(local(), LISTING + "store", "dev", "prod");
    }

    @Test
    void settingsOf_localWithoutRoot_refused() {
        assertRefused(with(local(), LISTING + "local.root", " "), LISTING + "local.root", "dev");
    }

    @Test
    void settingsOf_s3HttpOutsideDevTestLan_refused() {
        Map<String, String> plain = with(s3(), LISTING + "s3.endpoint", "http://127.0.0.1:9000");

        assertEquals(StoreKind.S3, settings(plain, "test").store());
        assertRefused(plain, LISTING + "s3.endpoint", "prod");
        assertRefused(plain, LISTING + "s3.endpoint");
    }

    @Test
    void settingsOf_s3MissingEndpointBucketOrKey_refused() {
        assertEquals(StoreKind.S3, settings(s3(), "prod").store());

        for (String property : List.of("s3.endpoint", "s3.quarantine-bucket", "s3.media-bucket", "s3.access-key-id",
                "s3.secret-access-key")) {
            assertRefused(with(s3(), LISTING + property, ""), LISTING + property, "prod");
            assertRefused(with(s3(), LISTING + property, "  "), LISTING + property, "dev");
        }
    }

    @Test
    void settingsOf_sameBucketTwice_refused() {
        assertRefused(with(s3(), LISTING + "s3.media-bucket", "listing-quarantine"), LISTING + "s3.media-bucket", "prod");
        assertRefused(with(s3(), LISTING + "s3.media-bucket", "LISTING-Quarantine"), LISTING + "s3.media-bucket", "prod");
    }

    @Test
    void settingsOf_listingBucketEqualsSurveyBucket_refused() {
        for (String listing : List.of("s3.quarantine-bucket", "s3.media-bucket")) {
            for (String survey : List.of("s3.quarantine-bucket", "s3.media-bucket")) {
                String name = s3().get(LISTING + listing);
                assertRefused(with(s3(), SURVEY + survey, name), LISTING + listing, "prod");
                assertRefused(with(s3(), SURVEY + survey, name.toUpperCase(java.util.Locale.ROOT)), LISTING + listing,
                        "prod");
            }
        }
    }

    @Test
    void settingsOf_accessKeyEqualsSurveys_refused() {
        assertRefused(with(s3(), SURVEY + "s3.access-key-id", "listing-key-0000"), LISTING + "s3.access-key-id", "prod");
    }

    @Test
    void settingsOf_surveyPropertiesEmpty_accepted() {
        Map<String, String> empty = s3();
        for (String property : List.of("store", "local.root", "s3.quarantine-bucket", "s3.media-bucket",
                "s3.access-key-id")) {
            empty.put(SURVEY + property, "");
        }

        assertEquals(StoreKind.S3, settings(empty, "prod").store());
        assertEquals(StoreKind.S3, settings(s3(), "prod").store());
        Map<String, String> others = with(with(with(s3(), SURVEY + "s3.quarantine-bucket", "survey-quarantine"),
                SURVEY + "s3.media-bucket", "survey-media"), SURVEY + "s3.access-key-id", "survey-key-0000");
        assertEquals(StoreKind.S3, settings(others, "prod").store());
    }

    @Test
    void settingsOf_uploadsOnWithoutStoreOrSpool_refused() {
        Map<String, String> on = with(with(local(), LISTING + "upload-enabled", "true"), LISTING + "spool-dir",
                temp.resolve("spool").toString());
        assertTrue(settings(on, "test").uploadEnabled());

        assertRefused(with(on, LISTING + "store", "none"), LISTING + "upload-enabled", "test");
        assertRefused(with(on, LISTING + "spool-dir", ""), LISTING + "spool-dir", "test");
    }

    @Test
    void settingsOf_localRootsNested_refused() {
        String root = temp.resolve("listing").toString();
        for (String survey : List.of(root, temp.toString(), temp.resolve("listing/inside").toString(),
                temp.resolve("listing/inside/../../listing").toString())) {
            Map<String, String> both = with(with(local(), SURVEY + "store", "local"), SURVEY + "local.root", survey);
            assertRefused(both, LISTING + "local.root", "dev");
        }

        Map<String, String> apart = with(with(local(), SURVEY + "store", "local"), SURVEY + "local.root",
                temp.resolve("listing-survey").toString());
        assertEquals(StoreKind.LOCAL, settings(apart, "dev").store());
    }

    @Test
    void settingsOf_surveyStoreNotLocal_rootsNotCompared() {
        for (String store : List.of("none", "s3", "")) {
            Map<String, String> stale = with(with(local(), SURVEY + "store", store), SURVEY + "local.root",
                    temp.resolve("listing").toString());
            assertEquals(StoreKind.LOCAL, settings(stale, "dev").store());
        }
    }

    @Test
    void settingsOf_unknownStoreOrNoBody_refused() {
        assertRefused(with(local(), LISTING + "store", "disk"), LISTING + "store", "dev");
        assertRefused(with(local(), LISTING + "bodies-per-instance", "0"), LISTING + "bodies-per-instance", "dev");
    }

    @Test
    void s3Settings_store_tableValues() {
        ListingPhotoSettings settings = settings(s3(), "prod");

        // E06-S13 spec 5.6: a connection for each of the 32 images the instance serves; the processing serves none
        assertEquals(s3SettingsWith(32),
                ListingPhotoConfig.s3Settings(settings.s3(), ListingPhotoConfig.SERVING_CONNECTIONS));
        assertEquals(s3SettingsWith(4),
                ListingPhotoConfig.s3Settings(settings.s3(), ListingPhotoConfig.PROCESSING_CONNECTIONS));
        assertFalse(settings.toString().contains("0000"), "no key in a printed form");
    }

    private static S3ClientSettings s3SettingsWith(int getConnections) {
        return new S3ClientSettings(URI.create("https://store.invalid"), "auto", "listing-quarantine",
                "listing-media", "listing-key-0000", "listing-secret-0000", getConnections, Duration.ofSeconds(2),
                Duration.ofSeconds(30));
    }

    private Map<String, String> local() {
        Map<String, String> properties = new HashMap<>();
        properties.put(LISTING + "store", "local");
        properties.put(LISTING + "local.root", temp.resolve("listing").toString());
        return properties;
    }

    private static Map<String, String> s3() {
        Map<String, String> properties = new HashMap<>();
        properties.put(LISTING + "store", "s3");
        properties.put(LISTING + "s3.endpoint", "https://store.invalid");
        properties.put(LISTING + "s3.quarantine-bucket", "listing-quarantine");
        properties.put(LISTING + "s3.media-bucket", "listing-media");
        properties.put(LISTING + "s3.access-key-id", "listing-key-0000");
        properties.put(LISTING + "s3.secret-access-key", "listing-secret-0000");
        return properties;
    }

    private static Map<String, String> with(Map<String, String> properties, String name, String value) {
        Map<String, String> changed = new HashMap<>(properties);
        changed.put(name, value);
        return changed;
    }

    private static ListingPhotoSettings settings(Map<String, String> properties, String... profiles) {
        try (AnnotationConfigApplicationContext context = start(properties, profiles)) {
            return context.getBean(ListingPhotoSettings.class);
        }
    }

    /** The start-up stops; its message names the property, and none of the configured values. */
    private static void assertRefused(Map<String, String> properties, String property, String... profiles) {
        Throwable refused = assertThrows(RuntimeException.class, () -> start(properties, profiles).close(),
                property + " in " + List.of(profiles));
        while (refused.getCause() != null) {
            refused = refused.getCause();
        }
        assertEquals(IllegalStateException.class, refused.getClass(), refused.toString());
        String message = refused.getMessage();
        assertTrue(message.contains(property), message);
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (entry.getValue().length() > "local".length()) {
                assertFalse(message.contains(entry.getValue()), "the value of " + entry.getKey());
            }
        }
    }

    private static AnnotationConfigApplicationContext start(Map<String, String> properties, String... profiles) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", new HashMap<>(properties)));
        context.register(ListingPhotoConfig.class);
        try {
            context.refresh();
        } catch (RuntimeException e) {
            context.close();
            throw e;
        }
        return context;
    }
}
