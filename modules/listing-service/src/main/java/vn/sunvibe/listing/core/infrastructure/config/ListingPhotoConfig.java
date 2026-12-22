package vn.sunvibe.listing.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;
import vn.sunvibe.listing.core.infrastructure.media.ListingPhotoSpoolAdapter;
import vn.sunvibe.listing.core.infrastructure.media.ListingPhotoStoreAdapter;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.S3ClientSettings;
import vn.sunvibe.media.store.S3MediaObjectStore;
import vn.sunvibe.media.store.UnconfiguredMediaObjectStore;
import vn.sunvibe.shared.time.AppClock;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * The listing photo settings, store and spool (listing-publish E06-S11 spec 5.6), read and checked once at start-up. A
 * configuration that opens uploads without a store or a spool, keeps a local or plain-http store outside the dev, test
 * and lan profiles, or shares a bucket, an access key or a local root with the survey photos (ADR-013 decision 2) stops
 * the start-up with a message that names the property and never the value.
 *
 * <p>The object store is an instance inside this class and never a bean: survey injects {@link MediaObjectStore} by
 * type, and listing's store must not reach it. Survey's settings are read as plain texts (E06S11-P11), with no
 * dependency on its classes (ADR-009).
 */
@Configuration
public class ListingPhotoConfig {

    /**
     * One connection for each image the instance opens at a time (ADR-011 decision 2; E06-S13 spec 5.6): a read that has
     * its slot never waits for another one's connection.
     */
    static final int SERVING_CONNECTIONS = PhotoReadSlots.READS_PER_INSTANCE;
    /** The store of the run and the sweep ({@link ListingPhotoProcessingConfig}) serves nobody. */
    static final int PROCESSING_CONNECTIONS = 4;
    static final Duration ACQUISITION_TIMEOUT = Duration.ofSeconds(2);
    static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(30);

    private static final Set<String> NON_PRODUCTION_PROFILES = Set.of("dev", "test", "lan");
    private static final String PREFIX = "app.listing.media.";
    private static final String STORE = PREFIX + "store";
    private static final String LOCAL_ROOT = PREFIX + "local.root";
    private static final String ENDPOINT = PREFIX + "s3.endpoint";
    private static final String QUARANTINE_BUCKET = PREFIX + "s3.quarantine-bucket";
    private static final String MEDIA_BUCKET = PREFIX + "s3.media-bucket";
    private static final String ACCESS_KEY_ID = PREFIX + "s3.access-key-id";

    /** What listing may not share with the survey photos, each a text of {@code app.survey.media}, blank for none. */
    record SurveyMedia(String store, String localRoot, String quarantineBucket, String mediaBucket,
                       String accessKeyId) {
    }

    @Bean
    ListingPhotoSettings listingPhotoSettings(
            Environment environment,
            @Value("${app.listing.media.upload-enabled:false}") boolean uploadEnabled,
            @Value("${app.listing.media.serving-enabled:true}") boolean servingEnabled,
            @Value("${app.listing.media.store:none}") String store,
            @Value("${app.listing.media.local.root:}") String localRoot,
            @Value("${app.listing.media.spool-dir:}") String spoolDir,
            @Value("${app.listing.media.s3.endpoint:}") String endpoint,
            @Value("${app.listing.media.s3.region:auto}") String region,
            @Value("${app.listing.media.s3.quarantine-bucket:}") String quarantineBucket,
            @Value("${app.listing.media.s3.media-bucket:}") String mediaBucket,
            @Value("${app.listing.media.s3.access-key-id:}") String accessKeyId,
            @Value("${app.listing.media.s3.secret-access-key:}") String secretAccessKey,
            @Value("${app.listing.media.bodies-per-instance:16}") int bodiesPerInstance,
            @Value("${app.survey.media.store:}") String surveyStore,
            @Value("${app.survey.media.local.root:}") String surveyLocalRoot,
            @Value("${app.survey.media.s3.quarantine-bucket:}") String surveyQuarantineBucket,
            @Value("${app.survey.media.s3.media-bucket:}") String surveyMediaBucket,
            @Value("${app.survey.media.s3.access-key-id:}") String surveyAccessKeyId) {
        ListingPhotoSettings configured = new ListingPhotoSettings(uploadEnabled, servingEnabled,
                storeOf(store), textOrNull(localRoot), textOrNull(spoolDir),
                new ListingPhotoSettings.S3(textOrNull(endpoint), region.strip(), textOrNull(quarantineBucket),
                        textOrNull(mediaBucket), textOrNull(accessKeyId), textOrNull(secretAccessKey)),
                bodiesPerInstance);
        return settingsOf(configured, new SurveyMedia(surveyStore.strip(), surveyLocalRoot.strip(),
                surveyQuarantineBucket.strip(), surveyMediaBucket.strip(), surveyAccessKeyId.strip()),
                isNonProduction(environment.getActiveProfiles()));
    }

    @Bean
    ListingPhotoStorePort listingPhotoStorePort(ListingPhotoSettings settings) {
        return new ListingPhotoStoreAdapter(storeOf(settings, SERVING_CONNECTIONS));
    }

    @Bean
    PhotoBodySpoolPort photoBodySpoolPort(ListingPhotoSettings settings) {
        return new ListingPhotoSpoolAdapter(
                settings.spoolDirOrNull() == null ? null : Path.of(settings.spoolDirOrNull()), AppClock::currentUTC);
    }

    /** The configured settings when nothing refuses them. */
    static ListingPhotoSettings settingsOf(ListingPhotoSettings configured, SurveyMedia survey, boolean nonProduction) {
        if (configured.bodiesPerInstance() < 1) {
            throw new IllegalStateException(PREFIX + "bodies-per-instance must be at least 1");
        }
        switch (configured.store()) {
            case LOCAL -> checkLocal(configured.localRootOrNull(), survey, nonProduction);
            case S3 -> checkS3(configured.s3(), survey, nonProduction);
            case NONE -> {
                // no photo can exist
            }
        }
        if (configured.uploadEnabled()) {
            if (configured.store() == StoreKind.NONE) {
                throw new IllegalStateException(PREFIX + "upload-enabled needs " + STORE);
            }
            if (configured.spoolDirOrNull() == null) {
                throw new IllegalStateException(PREFIX + "upload-enabled needs " + PREFIX + "spool-dir");
            }
        }
        return configured;
    }

    /** The connection settings of the listing's own S3 service, for a store that opens so many objects at a time. */
    static S3ClientSettings s3Settings(ListingPhotoSettings.S3 s3, int getConnections) {
        return new S3ClientSettings(URI.create(s3.endpointOrNull()), s3.region(), s3.quarantineBucketOrNull(),
                s3.mediaBucketOrNull(), s3.accessKeyIdOrNull(), s3.secretAccessKeyOrNull(), getConnections,
                ACQUISITION_TIMEOUT, SOCKET_TIMEOUT);
    }

    /** A new store of the listing's own; each caller holds and closes its instance. */
    static MediaObjectStore storeOf(ListingPhotoSettings settings, int getConnections) {
        return switch (settings.store()) {
            case NONE -> new UnconfiguredMediaObjectStore();
            case LOCAL -> new LocalMediaObjectStore(Path.of(settings.localRootOrNull()));
            case S3 -> S3MediaObjectStore.create(s3Settings(settings.s3(), getConnections));
        };
    }

    private static void checkLocal(String rootOrNull, SurveyMedia survey, boolean nonProduction) {
        if (!nonProduction) {
            throw new IllegalStateException(STORE + "=local is for dev, test and lan only");
        }
        if (rootOrNull == null) {
            throw new IllegalStateException(LOCAL_ROOT + " is required with " + STORE + "=local");
        }
        if (survey.store().equalsIgnoreCase(StoreKind.LOCAL.name()) && !survey.localRoot().isEmpty()) {
            Path listingRoot = absolute(rootOrNull);
            Path surveyRoot = absolute(survey.localRoot());
            if (listingRoot.startsWith(surveyRoot) || surveyRoot.startsWith(listingRoot)) {
                throw new IllegalStateException(LOCAL_ROOT + " must be apart from app.survey.media.local.root");
            }
        }
    }

    private static void checkS3(ListingPhotoSettings.S3 s3, SurveyMedia survey, boolean nonProduction) {
        require(s3.endpointOrNull(), ENDPOINT);
        require(s3.quarantineBucketOrNull(), QUARANTINE_BUCKET);
        require(s3.mediaBucketOrNull(), MEDIA_BUCKET);
        require(s3.accessKeyIdOrNull(), ACCESS_KEY_ID);
        require(s3.secretAccessKeyOrNull(), PREFIX + "s3.secret-access-key");
        if (!nonProduction && !s3.endpointOrNull().startsWith("https://")) {
            throw new IllegalStateException(ENDPOINT + " must be https outside dev, test and lan");
        }
        if (sameName(s3.quarantineBucketOrNull(), s3.mediaBucketOrNull())) {
            throw new IllegalStateException(MEDIA_BUCKET + " must differ from " + QUARANTINE_BUCKET);
        }
        refuseSurveyBucket(s3.quarantineBucketOrNull(), QUARANTINE_BUCKET, survey);
        refuseSurveyBucket(s3.mediaBucketOrNull(), MEDIA_BUCKET, survey);
        if (s3.accessKeyIdOrNull().equals(survey.accessKeyId())) {
            throw new IllegalStateException(ACCESS_KEY_ID + " must differ from app.survey.media.s3.access-key-id");
        }
    }

    private static void refuseSurveyBucket(String bucket, String property, SurveyMedia survey) {
        if (sameName(bucket, survey.quarantineBucket()) || sameName(bucket, survey.mediaBucket())) {
            throw new IllegalStateException(property + " must differ from both buckets of app.survey.media.s3");
        }
    }

    private static boolean sameName(String bucket, String other) {
        return bucket.toLowerCase(Locale.ROOT).equals(other.toLowerCase(Locale.ROOT));
    }

    private static void require(String valueOrNull, String property) {
        if (valueOrNull == null) {
            throw new IllegalStateException(property + " is required with " + STORE + "=s3");
        }
    }

    private static StoreKind storeOf(String store) {
        return switch (store.strip().toLowerCase(Locale.ROOT)) {
            case "none", "" -> StoreKind.NONE;
            case "local" -> StoreKind.LOCAL;
            case "s3" -> StoreKind.S3;
            default -> throw new IllegalStateException(STORE + " must be none, local or s3");
        };
    }

    /** The same rule as survey's start-up guard: an empty set of profiles counts as production. */
    static boolean isNonProduction(String[] profiles) {
        return profiles.length > 0 && Arrays.stream(profiles).allMatch(NON_PRODUCTION_PROFILES::contains);
    }

    private static Path absolute(String folder) {
        return Path.of(folder).toAbsolutePath().normalize();
    }

    static String textOrNull(String text) {
        String stripped = text.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
