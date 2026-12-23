package vn.sunvibe.listing.core.infrastructure.config;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoProcessingJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoSweepJob;
import vn.sunvibe.media.processor.ImageNormalizer;
import vn.sunvibe.media.processor.IsolatedProcessorClient;
import vn.sunvibe.media.scan.ClamAvScanner;
import vn.sunvibe.media.scan.MalwareScanner;
import vn.sunvibe.media.scan.StubMalwareScanner;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.S3MediaObjectStore;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings of the listing photos' processing read at start-up (listing-publish E06-S12 spec 5.6; ADR-013 decision 2)
 * and the clients built from them: off by default, and every configuration that would check photos without a store, a
 * scanner or a processor, check them with the test scanner in production, take photos there unchecked or share survey's
 * processor there stops the start-up. Each case starts the real configurations from property texts, so the names are held
 * too; a refusal names the property and never the value.
 */
class ListingPhotoProcessingConfigTest {

    private static final String LISTING = "app.listing.media.";
    private static final String SURVEY = "app.survey.media.";
    private static final String VERSION = "test-processor:1";
    private static final List<String> NON_PRODUCTION = List.of("dev", "test", "lan");

    @TempDir
    Path temp;

    @Test
    void settings_nothingConfigured_offWithTheTableValues() {
        assertEquals(new ListingPhotoProcessingSettings(false, ScannerKind.NONE, null, 3310, Duration.ofSeconds(30),
                ProcessorKind.NONE, null, 7300, null, Duration.ofSeconds(5), Duration.ofSeconds(10),
                Duration.ofMinutes(5)), settings(Map.of(), "prod"));
    }

    @Test
    void settings_processingWithoutEachNeed_refusedNamesPropertyNotValue() {
        for (String profile : List.of("dev", "prod")) {
            assertTrue(settings(processing(), profile).processingEnabled());

            assertRefused(with(processing(), LISTING + "store", "none"), LISTING + "store", profile);
            assertRefused(with(processing(), LISTING + "scanner", "none"), LISTING + "scanner", profile);
            assertRefused(with(processing(), LISTING + "scanner", "another-scanner"), LISTING + "scanner", profile);
            assertRefused(with(processing(), LISTING + "clamav.host", " "), LISTING + "clamav.host", profile);
            assertRefused(with(processing(), LISTING + "processor.kind", "none"), LISTING + "processor.kind", profile);
            assertRefused(with(processing(), LISTING + "processor.kind", "another-kind"), LISTING + "processor.kind",
                    profile);
            assertRefused(with(processing(), LISTING + "processor.host", ""), LISTING + "processor.host", profile);
            for (String version : List.of("", "-starts-wrong", "has a blank", "v".repeat(101))) {
                assertRefused(with(processing(), LISTING + "processor.version", version),
                        LISTING + "processor.version", profile);
            }
        }
    }

    @Test
    void settings_stubScannerInProduction_refusedAlsoWhenOff() {
        Map<String, String> stub = with(processing(), LISTING + "scanner", "stub");
        for (Map<String, String> properties : List.of(stub, with(stub, LISTING + "processing-enabled", "false"))) {
            assertRefused(properties, LISTING + "scanner", "prod");
            assertRefused(properties, LISTING + "scanner");
            assertRefused(properties, LISTING + "scanner", "dev", "prod");
        }
    }

    @Test
    void settings_uploadsWithoutProcessingInProduction_refused() {
        Map<String, String> uploads = uploads();
        assertTrue(settings(uploads, "prod").processingEnabled());

        Map<String, String> unchecked = with(uploads, LISTING + "processing-enabled", "false");
        assertRefused(unchecked, LISTING + "upload-enabled", "prod");
        assertRefused(unchecked, LISTING + "processing-enabled", "prod");
        assertRefused(unchecked, LISTING + "processing-enabled");
    }

    @Test
    void settings_surveysProcessorInProduction_refused() {
        Map<String, String> shared = sharedProcessor();
        assertRefused(shared, LISTING + "processor.host", "prod");
        assertRefused(with(with(shared, SURVEY + "processor.kind", "ISOLATED"), SURVEY + "processor.host",
                "Processor.Invalid"), LISTING + "processor.port", "prod");

        for (Map<String, String> apart : List.of(with(shared, LISTING + "processor.port", "7301"),
                with(shared, SURVEY + "processor.host", "survey-processor.invalid"),
                with(shared, SURVEY + "processor.kind", "none"), with(shared, SURVEY + "processor.kind", ""))) {
            assertTrue(settings(apart, "prod").processingEnabled());
        }
    }

    /** The test scanner, photos taken unchecked and survey's own processor are for a developer's machine. */
    @Test
    void settings_devTestLan_allThreeAllowed() {
        for (String profile : NON_PRODUCTION) {
            assertEquals(ScannerKind.STUB, settings(with(processing(), LISTING + "scanner", "stub"), profile).scanner());
            assertFalse(settings(with(uploads(), LISTING + "processing-enabled", "false"), profile).processingEnabled());
            assertTrue(settings(sharedProcessor(), profile).processingEnabled());
        }
    }

    @Test
    void clients_processingOff_storeOnly() {
        Map<String, String> off = with(processing(), LISTING + "processing-enabled", "false");
        try (AnnotationConfigApplicationContext context = start(off, "prod")) {
            ListingPhotoClients clients = context.getBean(ListingPhotoClients.class);

            assertInstanceOf(S3MediaObjectStore.class, clients.store());
            assertFalse(clients.canProcess());
            assertThrows(IllegalStateException.class, clients::scanner);
            assertThrows(IllegalStateException.class, clients::normalizer);
        }
    }

    @Test
    void clients_processingOn_ownInstances() throws IOException {
        Map<String, String> local = with(with(processing(), LISTING + "store", "local"), LISTING + "local.root",
                temp.resolve("listing").toString());
        try (AnnotationConfigApplicationContext context = start(local, "dev")) {
            ListingPhotoClients clients = context.getBean(ListingPhotoClients.class);

            assertTrue(clients.canProcess());
            assertInstanceOf(LocalMediaObjectStore.class, clients.store());
            assertInstanceOf(ClamAvScanner.class, clients.scanner());
            assertInstanceOf(IsolatedProcessorClient.class, clients.normalizer());
            assertEquals(VERSION, clients.normalizer().processorVersion());
        }
        try (AnnotationConfigApplicationContext context = start(with(local, LISTING + "scanner", "stub"), "dev")) {
            assertInstanceOf(StubMalwareScanner.class, context.getBean(ListingPhotoClients.class).scanner());
        }
        // the upload has connections of its own: they work on when the holder's are closed
        try (StoreServer server = new StoreServer();
             AnnotationConfigApplicationContext context = start(server.properties(), "dev")) {
            context.getBean(ListingPhotoClients.class).close();

            context.getBean(ListingPhotoStorePort.class).delete("01PHOTO/01TOKEN");
            assertEquals(1, server.requests.get());
        }
    }

    /** Survey injects each of these types, so a bean of listing's would take its place (E06S11-D9). */
    @Test
    void context_beans_noLibraryType() {
        try (AnnotationConfigApplicationContext context = start(processing(), "prod")) {
            assertEquals(1, context.getBeanNamesForType(ListingPhotoClients.class).length);
            for (Class<?> type : List.of(MediaObjectStore.class, MalwareScanner.class, ImageNormalizer.class)) {
                assertEquals(0, context.getBeanNamesForType(type).length, type.getSimpleName());
            }
        }
    }

    @Test
    void context_closed_storeClosed() throws IOException {
        try (StoreServer server = new StoreServer()) {
            AnnotationConfigApplicationContext context = start(server.properties(), "dev");
            MediaObjectStore store = context.getBean(ListingPhotoClients.class).store();
            store.delete(Bucket.MEDIA, "01PHOTO/1/FULL");
            assertEquals(1, server.requests.get());

            context.close();

            // what the closed connection pool answers; an open store would have reached the service again
            assertThrows(IllegalStateException.class, () -> store.delete(Bucket.MEDIA, "01PHOTO/1/FULL"));
            assertEquals(1, server.requests.get());
        }
    }

    /** Photos checked with a scanner and a processor of the listing's own, on an S3 store: valid in every profile. */
    private static Map<String, String> processing() {
        Map<String, String> properties = new HashMap<>();
        properties.put(LISTING + "store", "s3");
        properties.put(LISTING + "s3.endpoint", "https://store.invalid");
        properties.put(LISTING + "s3.quarantine-bucket", "listing-quarantine");
        properties.put(LISTING + "s3.media-bucket", "listing-media");
        properties.put(LISTING + "s3.access-key-id", "listing-key-0000");
        properties.put(LISTING + "s3.secret-access-key", "listing-secret-0000");
        properties.put(LISTING + "processing-enabled", "true");
        properties.put(LISTING + "scanner", "clamav");
        properties.put(LISTING + "clamav.host", "clamd.invalid");
        properties.put(LISTING + "processor.kind", "isolated");
        properties.put(LISTING + "processor.host", "processor.invalid");
        properties.put(LISTING + "processor.version", VERSION);
        return properties;
    }

    /** {@link #processing} with uploads on. */
    private Map<String, String> uploads() {
        return with(with(processing(), LISTING + "upload-enabled", "true"), LISTING + "spool-dir",
                temp.resolve("spool").toString());
    }

    /** {@link #processing} on the very processor survey names. */
    private static Map<String, String> sharedProcessor() {
        return with(with(with(processing(), SURVEY + "processor.kind", "isolated"), SURVEY + "processor.host",
                "processor.invalid"), SURVEY + "processor.port", "7300");
    }

    private static Map<String, String> with(Map<String, String> properties, String name, String value) {
        Map<String, String> changed = new HashMap<>(properties);
        changed.put(name, value);
        return changed;
    }

    private static ListingPhotoProcessingSettings settings(Map<String, String> properties, String... profiles) {
        try (AnnotationConfigApplicationContext context = start(properties, profiles)) {
            return context.getBean(ListingPhotoProcessingSettings.class);
        }
    }

    /** The start-up stops; its message names the property, and no configured host, version, folder or key. */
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
            if (entry.getValue().length() > "isolated".length()) {
                assertFalse(message.contains(entry.getValue()), "the value of " + entry.getKey());
            }
        }
    }

    private static AnnotationConfigApplicationContext start(Map<String, String> properties, String... profiles) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", new HashMap<>(properties)));
        // as Spring Boot reads a time such as 5s
        context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        context.register(ListingPhotoConfig.class, ListingPhotoProcessingConfig.class);
        // the two jobs are components of the application; these find no work
        context.registerBean(ListingPhotoProcessingJob.class, () -> new ListingPhotoProcessingJob(() -> false));
        context.registerBean(ListingPhotoSweepJob.class, () -> new ListingPhotoSweepJob(() -> { }));
        try {
            context.refresh();
        } catch (RuntimeException e) {
            context.close();
            throw e;
        }
        return context;
    }

    /** An S3 service on this machine that answers every request 204 and counts them. */
    private static final class StoreServer implements AutoCloseable {

        private final AtomicInteger requests = new AtomicInteger();
        private final HttpServer server;

        private StoreServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            server.start();
        }

        private Map<String, String> properties() {
            return with(processing(), LISTING + "s3.endpoint", "http://127.0.0.1:" + server.getAddress().getPort());
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
