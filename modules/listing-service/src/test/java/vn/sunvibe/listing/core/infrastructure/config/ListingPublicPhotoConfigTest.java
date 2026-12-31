package vn.sunvibe.listing.core.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.TaskScheduler;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoVariantReadPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoSweepPort;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyRemovalJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPublicPhotoSweepJob;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.PublicMediaObjectStore;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings of the public photo store read at start-up (listing-publish E06-S14 spec 5.10; ADR-013 amendment, point 7):
 * publication off and no store by default, and every configuration the spec refuses stops the start-up. Each case starts
 * the real configuration classes from property texts, in the form of {@link ListingPhotoConfigTest}; a refusal names the
 * property and its variable and never a value.
 */
class ListingPublicPhotoConfigTest {

    private static final String PUBLIC = "app.listing.public-media.";
    private static final String LISTING = "app.listing.media.";
    private static final String SURVEY = "app.survey.media.";
    private static final String IMAGE = "0123456789abcdef0123456789abcdef";
    private static final Duration TIME = Duration.ofSeconds(5);
    private static final byte[] BYTES = {1, 2, 3};

    @TempDir
    Path temp;

    private int asked;

    @Test
    void none_default_startsPublicationOff() {
        try (AnnotationConfigApplicationContext context = start(Map.of(), "prod")) {
            assertEquals(new PhotoPublicationSettings(false, false), context.getBean(PhotoPublicationSettings.class));
            assertEquals(PhotoPublicationSettings.OFF, context.getBean(PhotoPublicationSettings.class));
        }
    }

    /** Survey injects its store by type, and a scheduler of listing's would switch off Spring Boot's own. */
    @Test
    void stores_areNoBeans() {
        try (AnnotationConfigApplicationContext context = start(publicLocal(), "dev")) {
            for (Class<?> type : List.of(MediaObjectStore.class, PublicMediaObjectStore.class, TaskScheduler.class,
                    Executor.class)) {
                assertEquals(0, context.getBeanNamesForType(type).length, type.getSimpleName());
            }
            for (Class<?> port : List.of(PhotoVariantReadPort.class, PublicPhotoPutPort.class, PublicPhotoDeletePort.class,
                    PublicPhotoSweepPort.class)) {
                assertEquals(1, context.getBeanNamesForType(port).length, port.getSimpleName());
            }
        }
    }

    @Test
    void none_eachPort_notConfigured() {
        try (AnnotationConfigApplicationContext context = start(Map.of(), "prod")) {
            PublicPhotoPutPort put = context.getBean(PublicPhotoPutPort.class);
            PublicPhotoDeletePort delete = context.getBean(PublicPhotoDeletePort.class);
            PublicPhotoSweepPort sweep = context.getBean(PublicPhotoSweepPort.class);
            PhotoVariantReadPort reader = context.getBean(PhotoVariantReadPort.class);

            assertThrows(PhotoStoreUnavailableException.class, () -> put.put(IMAGE, VariantKind.PREVIEW, BYTES, TIME));
            assertThrows(PhotoStoreUnavailableException.class, () -> delete.delete(List.of("a"), TIME));
            assertThrows(PhotoStoreUnavailableException.class, () -> sweep.list(null, TIME));
            assertThrows(PhotoStoreUnavailableException.class, () -> sweep.delete(List.of("a"), TIME));
            assertThrows(PhotoStoreUnavailableException.class,
                    () -> reader.read(PhotoFixtures.photoId(1), 1, VariantKind.PREVIEW, 3));
        }
    }

    @Test
    void insideDev_localOverHttp_starts() throws Exception {
        Map<String, String> on = with(publicLocal(), PUBLIC + "publication-enabled", "true");
        for (String profile : List.of("dev", "test", "lan")) {
            try (AnnotationConfigApplicationContext context = start(on, profile)) {
                assertEquals(new PhotoPublicationSettings(true, true), context.getBean(PhotoPublicationSettings.class));
                assertEquals(PublicPhotoPutPort.Outcome.CREATED, context.getBean(PublicPhotoPutPort.class).put(
                        "%032d".formatted(profile.length() + profile.charAt(0)), VariantKind.PREVIEW, BYTES, TIME));
                context.getBean(PublicPhotoPutPort.class).put(IMAGE, VariantKind.THUMBNAIL, BYTES, TIME);
                assertArrayEquals(BYTES, get(on.get(PUBLIC + "base-url") + "/" + IMAGE + "/400.jpg"));
                context.getBean(PublicPhotoDeletePort.class).delete(List.of(IMAGE + "/400.jpg"), TIME);
            }
        }
        assertDoesNotThrow(() -> start(with(publicS3(), PUBLIC + "s3.endpoint", "http://127.0.0.1:9000"), "test").close());
        assertDoesNotThrow(() -> start(publicS3(), "prod").close());
    }

    @Test
    void publicationOn_withoutPublicStore_refused() {
        Map<String, String> on = with(privateLocal(), PUBLIC + "publication-enabled", "true");

        assertRefused(on, "publication-enabled", "LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED", "dev");
        assertRefused(on, "store", "LISTING_PUBLIC_MEDIA_STORE", "dev");
    }

    /** Without the private store the worker could read nothing, and every shown photo would be recorded as failed. */
    @Test
    void publicationOn_withoutPrivateStore_refused() {
        Map<String, String> on = with(with(publicLocal(), PUBLIC + "publication-enabled", "true"), LISTING + "store",
                "none");

        assertTrue(refusal(on, "dev").contains(LISTING + "store"));
        assertRefused(on, "publication-enabled", "LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED", "dev");
        assertDoesNotThrow(() -> start(with(on, PUBLIC + "publication-enabled", "false"), "dev").close());
    }

    @Test
    void s3_eachMissingValue_refused() {
        Map<String, String> variables = Map.of("s3.endpoint", "LISTING_PUBLIC_MEDIA_S3_ENDPOINT", "s3.bucket",
                "LISTING_PUBLIC_MEDIA_S3_BUCKET", "s3.access-key-id", "LISTING_PUBLIC_MEDIA_S3_ACCESS_KEY_ID",
                "s3.secret-access-key", "LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY", "base-url",
                "LISTING_PUBLIC_MEDIA_BASE_URL");
        variables.forEach((property, variable) -> {
            assertRefused(with(publicS3(), PUBLIC + property, ""), property, variable, "prod");
            assertRefused(with(publicS3(), PUBLIC + property, "  "), property, variable, "dev");
        });
    }

    @Test
    void local_missingRootOrBaseUrl_refused() {
        assertRefused(with(publicLocal(), PUBLIC + "local.root", " "), "local.root", "LISTING_PUBLIC_MEDIA_LOCAL_ROOT",
                "dev");
        assertRefused(with(publicLocal(), PUBLIC + "base-url", ""), "base-url", "LISTING_PUBLIC_MEDIA_BASE_URL", "dev");
    }

    @Test
    void baseUrl_notAnOrigin_refused() {
        for (String address : List.of("https://images.invalid/photos", "https://images.invalid/", "https://images.invalid?a=b",
                "https://images.invalid#a", "https://someone@images.invalid", "images.invalid", "//images.invalid",
                "ftp://images.invalid", "https://", "https://images.invalid:0", "https://images.invalid:70000",
                "https://images invalid")) {
            assertRefused(with(publicS3(), PUBLIC + "base-url", address), "base-url", "LISTING_PUBLIC_MEDIA_BASE_URL",
                    "dev");
        }
    }

    /** An address the client cannot use would otherwise stop the start with a message that quotes it. */
    @Test
    void endpoint_notAnAddress_refused() {
        for (String address : List.of("https://store invalid", "store.invalid", "ftp://store.invalid", "https://")) {
            assertRefused(with(publicS3(), PUBLIC + "s3.endpoint", address), "s3.endpoint",
                    "LISTING_PUBLIC_MEDIA_S3_ENDPOINT", "dev");
        }
    }

    @Test
    void outsideDevTestLan_localOrHttp_refused() {
        for (String[] profiles : new String[][] {{}, {"prod"}, {"dev", "prod"}}) {
            assertRefused(publicOnly(publicLocal()), "store", "LISTING_PUBLIC_MEDIA_STORE", profiles);
            assertRefused(with(publicS3(), PUBLIC + "s3.endpoint", "http://store.invalid"), "s3.endpoint",
                    "LISTING_PUBLIC_MEDIA_S3_ENDPOINT", profiles);
            assertRefused(with(publicS3(), PUBLIC + "base-url", "http://images.invalid"), "base-url",
                    "LISTING_PUBLIC_MEDIA_BASE_URL", profiles);
        }
    }

    @Test
    void bucket_equalsAPrivateOne_refused() {
        for (String property : List.of(LISTING + "s3.quarantine-bucket", LISTING + "s3.media-bucket",
                SURVEY + "s3.quarantine-bucket", SURVEY + "s3.media-bucket")) {
            String name = publicS3().get(property);
            for (String bucket : List.of(name, name.toUpperCase(Locale.ROOT))) {
                assertRefused(with(publicS3(), PUBLIC + "s3.bucket", bucket), "s3.bucket", "LISTING_PUBLIC_MEDIA_S3_BUCKET",
                        "prod");
            }
        }
    }

    @Test
    void accessKey_equalsListingsOrSurveys_refused() {
        for (String property : List.of(LISTING + "s3.access-key-id", SURVEY + "s3.access-key-id")) {
            assertRefused(with(publicS3(), PUBLIC + "s3.access-key-id", publicS3().get(property)), "s3.access-key-id",
                    "LISTING_PUBLIC_MEDIA_S3_ACCESS_KEY_ID", "prod");
        }
    }

    /** Both ways: a folder inside the public one would be served, and one around it would take public files for its own. */
    @Test
    void localRoot_insideOrAroundAPrivateFolder_refused() {
        Path folder = temp.resolve("private/folder");
        for (String property : List.of(LISTING + "local.root", LISTING + "spool-dir", SURVEY + "local.root",
                SURVEY + "spool-dir")) {
            Map<String, String> beside = with(publicLocal(), property, folder.toString());
            assertDoesNotThrow(() -> start(beside, "dev").close(), property);
            for (Path root : List.of(folder, folder.resolve("inside"), folder.getParent(),
                    folder.resolve("inside/../../folder"))) {
                assertRefused(with(beside, PUBLIC + "local.root", root.toString()), "local.root",
                        "LISTING_PUBLIC_MEDIA_LOCAL_ROOT", "dev");
            }
        }
    }

    @Test
    void store_unknownName_refused() {
        assertRefused(with(publicLocal(), PUBLIC + "store", "disk"), "store", "LISTING_PUBLIC_MEDIA_STORE", "dev");
    }

    /** Without a store nobody could remove a copy that is still on record; and a wrong setting is told before that. */
    @Test
    void copyOnRecord_noStore_refusedAfterTheSettings() {
        InMemoryListingPhotoCopyRepository copies = recorded();

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> root(() -> start(copies, Map.of(), "prod").close()));
        assertTrue(refused.getMessage().contains(PUBLIC + "store") && refused.getMessage()
                .contains("LISTING_PUBLIC_MEDIA_STORE"), refused.getMessage());
        assertEquals(1, asked);

        asked = 0;
        assertThrows(IllegalStateException.class, () -> root(() -> start(copies, with(Map.of(), PUBLIC + "base-url",
                "https://images.invalid/a"), "prod").close()));
        assertEquals(0, asked, "asked before the settings hold");

        assertDoesNotThrow(() -> start(copies, publicLocal(), "dev").close());
        assertEquals(0, asked, "a store can remove it");
    }

    @Test
    void settings_toString_namesNoValue() {
        try (AnnotationConfigApplicationContext context = start(publicS3(), "prod")) {
            String text = context.getBean(ListingPublicPhotoConfig.PublicMedia.class).toString();

            for (Map.Entry<String, String> entry : publicOnly(publicS3()).entrySet()) {
                assertFalse(entry.getValue().length() > "false".length() && text.contains(entry.getValue()),
                        "the value of " + entry.getKey());
            }
            assertEquals("PhotoPublicationSettings[publicationEnabled=false, storeConfigured=true]",
                    context.getBean(PhotoPublicationSettings.class).toString());
        }
    }

    private InMemoryListingPhotoCopyRepository recorded() {
        return new InMemoryListingPhotoCopyRepository(new InMemoryListingPhotoRepository()) {
            @Override
            public boolean anyNotGone() {
                asked++;
                return true;
            }
        };
    }

    private Map<String, String> privateLocal() {
        Map<String, String> properties = new HashMap<>();
        properties.put(LISTING + "store", "local");
        properties.put(LISTING + "local.root", temp.resolve("listing").toString());
        properties.put(LISTING + "spool-dir", temp.resolve("listing-spool").toString());
        properties.put(SURVEY + "store", "local");
        properties.put(SURVEY + "local.root", temp.resolve("survey").toString());
        properties.put(SURVEY + "spool-dir", temp.resolve("survey-spool").toString());
        return properties;
    }

    /** Both private stores beside a public one, each in its folder. */
    private Map<String, String> publicLocal() {
        Map<String, String> properties = privateLocal();
        properties.put(PUBLIC + "store", "local");
        properties.put(PUBLIC + "local.root", temp.resolve("public").toString());
        properties.put(PUBLIC + "base-url", "http://127.0.0.1:" + freePort());
        return properties;
    }

    private static Map<String, String> publicS3() {
        Map<String, String> properties = new HashMap<>();
        properties.put(LISTING + "store", "s3");
        properties.put(LISTING + "s3.endpoint", "https://store.invalid");
        properties.put(LISTING + "s3.quarantine-bucket", "listing-quarantine");
        properties.put(LISTING + "s3.media-bucket", "listing-media");
        properties.put(LISTING + "s3.access-key-id", "listing-key-0000");
        properties.put(LISTING + "s3.secret-access-key", "listing-secret-0000");
        properties.put(SURVEY + "store", "s3");
        properties.put(SURVEY + "s3.quarantine-bucket", "survey-quarantine");
        properties.put(SURVEY + "s3.media-bucket", "survey-media");
        properties.put(SURVEY + "s3.access-key-id", "survey-key-0000");
        properties.put(PUBLIC + "store", "s3");
        properties.put(PUBLIC + "s3.endpoint", "https://public-store.invalid");
        properties.put(PUBLIC + "s3.bucket", "listing-public");
        properties.put(PUBLIC + "s3.access-key-id", "publish-key-0000");
        properties.put(PUBLIC + "s3.secret-access-key", "publish-secret-0000");
        properties.put(PUBLIC + "base-url", "https://images.invalid");
        return properties;
    }

    /** The settings of the public store alone: the private ones refuse on their own outside dev, test and lan. */
    private static Map<String, String> publicOnly(Map<String, String> properties) {
        Map<String, String> own = new HashMap<>(properties);
        own.keySet().removeIf(name -> !name.startsWith(PUBLIC));
        return own;
    }

    private static Map<String, String> with(Map<String, String> properties, String name, String value) {
        Map<String, String> changed = new HashMap<>(properties);
        changed.put(name, value);
        return changed;
    }

    private static void assertRefused(Map<String, String> properties, String property, String variable,
                                      String... profiles) {
        String message = refusal(properties, profiles);
        assertTrue(message.contains(PUBLIC + property), message);
        assertTrue(message.contains(variable), message);
    }

    /** The message of the start-up that stopped; it holds none of the configured values. */
    private static String refusal(Map<String, String> properties, String... profiles) {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> root(() -> start(properties, profiles).close()), "in " + List.of(profiles));
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (entry.getValue().strip().length() > "local".length()) {
                assertFalse(refused.getMessage().contains(entry.getValue()), "the value of " + entry.getKey());
            }
        }
        return refused.getMessage();
    }

    /** Runs the start and throws the first cause of its failure. */
    private static void root(Runnable start) {
        try {
            start.run();
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            throw cause instanceof RuntimeException first ? first : e;
        }
    }

    private static AnnotationConfigApplicationContext start(Map<String, String> properties, String... profiles) {
        return start(new InMemoryListingPhotoCopyRepository(new InMemoryListingPhotoRepository()), properties, profiles);
    }

    private static AnnotationConfigApplicationContext start(ListingPhotoCopyDomainRepository copies,
                                                            Map<String, String> properties, String... profiles) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", new HashMap<>(properties)));
        // as Spring Boot reads a time such as 5s
        context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        context.registerBean(ListingPhotoCopyDomainRepository.class, () -> copies);
        // none of the jobs comes to its turn: each context is closed long before the first poll
        context.registerBean(ListingPhotoCopyJob.class, () -> new ListingPhotoCopyJob(null));
        context.registerBean(ListingPhotoCopyRemovalJob.class, () -> new ListingPhotoCopyRemovalJob(null));
        context.registerBean(ListingPublicPhotoSweepJob.class, () -> new ListingPublicPhotoSweepJob(null));
        context.register(ListingPhotoConfig.class, ListingPublicPhotoConfig.class);
        try {
            context.refresh();
        } catch (RuntimeException e) {
            context.close();
            throw e;
        }
        return context;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] get(String address) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create(address)).timeout(TIME).build(),
                    HttpResponse.BodyHandlers.ofByteArray()).body();
        }
    }
}
