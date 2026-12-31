package vn.sunvibe.listing.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.infrastructure.media.PhotoVariantReadAdapter;
import vn.sunvibe.listing.core.infrastructure.media.PublicPhotoStoreAdapter;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyRemovalJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPublicPhotoSweepJob;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.LocalPublicMediaObjectStore;
import vn.sunvibe.media.store.S3ClientSettings;
import vn.sunvibe.media.store.S3MediaObjectStore;
import vn.sunvibe.media.store.S3PublicMediaObjectStore;
import vn.sunvibe.media.store.UnconfiguredMediaObjectStore;
import vn.sunvibe.media.store.UnconfiguredPublicMediaObjectStore;
import vn.sunvibe.shared.time.AppClock;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * The public store of the listing photos' copies and the switch of their publication (listing-publish E06-S14 spec 5.10;
 * ADR-013 amendment, points 6 and 7), read and checked once at start-up. A message names the property and its variable and
 * never the value. The zone and the purge token of the image domain are checked by the configuration of its host in
 * {@code app}.
 *
 * <p>Neither store is a bean: survey injects its own by type. Survey's settings are read as plain texts, with no
 * dependency on its classes (ADR-009).
 */
@Configuration
public class ListingPublicPhotoConfig {

    /** One for each thread that calls the public store: the four of its loops and the one of the removal consumer. */
    static final int PUBLIC_CONNECTIONS = 5;

    private static final String PREFIX = "app.listing.public-media.";
    private static final String PUBLICATION_ENABLED =
            PREFIX + "publication-enabled (LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED)";
    private static final String STORE = PREFIX + "store (LISTING_PUBLIC_MEDIA_STORE)";
    private static final String LOCAL_ROOT = PREFIX + "local.root (LISTING_PUBLIC_MEDIA_LOCAL_ROOT)";
    private static final String ENDPOINT = PREFIX + "s3.endpoint (LISTING_PUBLIC_MEDIA_S3_ENDPOINT)";
    private static final String BUCKET = PREFIX + "s3.bucket (LISTING_PUBLIC_MEDIA_S3_BUCKET)";
    private static final String ACCESS_KEY_ID = PREFIX + "s3.access-key-id (LISTING_PUBLIC_MEDIA_S3_ACCESS_KEY_ID)";
    private static final String SECRET_ACCESS_KEY =
            PREFIX + "s3.secret-access-key (LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY)";
    private static final String BASE_URL = PREFIX + "base-url (LISTING_PUBLIC_MEDIA_BASE_URL)";
    private static final String HTTPS_ONLY = " must be https outside dev, test and lan";
    private static final int MAX_PORT = 65_535;

    /** The settings of the public store; a blank text is null. */
    record PublicMedia(boolean publicationEnabled, StoreKind store, String localRootOrNull, String endpointOrNull,
                       String region, String bucketOrNull, String accessKeyIdOrNull, String secretAccessKeyOrNull,
                       String baseUrlOrNull) {

        /** Neither a folder, an address, a bucket nor a key is printed. */
        @Override
        public String toString() {
            return "PublicMedia[publicationEnabled=" + publicationEnabled + ", store=" + store + "]";
        }
    }

    /** What the public store may share with neither side's private photos; survey's are texts of its own settings. */
    record PrivateMedia(StoreKind listingStore, List<String> buckets, List<String> accessKeyIds, List<String> folders) {

        @Override
        public String toString() {
            return "PrivateMedia[listingStore=" + listingStore + "]";
        }
    }

    @Bean
    PublicMedia publicMedia(
            Environment environment,
            ListingPhotoSettings uploads,
            @Value("${app.listing.public-media.publication-enabled:false}") boolean publicationEnabled,
            @Value("${app.listing.public-media.store:none}") String store,
            @Value("${app.listing.public-media.local.root:}") String localRoot,
            @Value("${app.listing.public-media.s3.endpoint:}") String endpoint,
            @Value("${app.listing.public-media.s3.region:auto}") String region,
            @Value("${app.listing.public-media.s3.bucket:}") String bucket,
            @Value("${app.listing.public-media.s3.access-key-id:}") String accessKeyId,
            @Value("${app.listing.public-media.s3.secret-access-key:}") String secretAccessKey,
            @Value("${app.listing.public-media.base-url:}") String baseUrl,
            @Value("${app.survey.media.local.root:}") String surveyLocalRoot,
            @Value("${app.survey.media.spool-dir:}") String surveySpoolDir,
            @Value("${app.survey.media.s3.quarantine-bucket:}") String surveyQuarantineBucket,
            @Value("${app.survey.media.s3.media-bucket:}") String surveyMediaBucket,
            @Value("${app.survey.media.s3.access-key-id:}") String surveyAccessKeyId) {
        PublicMedia configured = new PublicMedia(publicationEnabled, storeOf(store),
                ListingPhotoConfig.textOrNull(localRoot), ListingPhotoConfig.textOrNull(endpoint), region.strip(),
                ListingPhotoConfig.textOrNull(bucket), ListingPhotoConfig.textOrNull(accessKeyId),
                ListingPhotoConfig.textOrNull(secretAccessKey), ListingPhotoConfig.textOrNull(baseUrl));
        PrivateMedia others = new PrivateMedia(uploads.store(),
                present(uploads.s3().quarantineBucketOrNull(), uploads.s3().mediaBucketOrNull(),
                        ListingPhotoConfig.textOrNull(surveyQuarantineBucket),
                        ListingPhotoConfig.textOrNull(surveyMediaBucket)),
                present(uploads.s3().accessKeyIdOrNull(), ListingPhotoConfig.textOrNull(surveyAccessKeyId)),
                present(uploads.localRootOrNull(), uploads.spoolDirOrNull(),
                        ListingPhotoConfig.textOrNull(surveyLocalRoot), ListingPhotoConfig.textOrNull(surveySpoolDir)));
        check(configured, others, ListingPhotoConfig.isNonProduction(environment.getActiveProfiles()));
        return configured;
    }

    /**
     * Made once the settings hold: only then is the database asked whether a copy is on record that is not GONE. Without a
     * store nobody could remove it.
     */
    @Bean
    PhotoPublicationSettings photoPublicationSettings(PublicMedia configured, ListingPhotoCopyDomainRepository copies) {
        boolean storeConfigured = configured.store() != StoreKind.NONE;
        if (!storeConfigured && copies.anyNotGone()) {
            throw new IllegalStateException(STORE + " is required while a public copy of a photo is on record that is not"
                    + " removed (listing_photo_copies)");
        }
        return new PhotoPublicationSettings(configured.publicationEnabled(), storeConfigured);
    }

    @Bean
    PublicPhotoStoreAdapter publicPhotoStoreAdapter(PublicMedia configured) {
        return new PublicPhotoStoreAdapter(switch (configured.store()) {
            case NONE -> new UnconfiguredPublicMediaObjectStore();
            case LOCAL -> LocalPublicMediaObjectStore.open(Path.of(configured.localRootOrNull()),
                    URI.create(configured.baseUrlOrNull()));
            case S3 -> S3PublicMediaObjectStore.create(new S3ClientSettings(URI.create(configured.endpointOrNull()),
                    configured.region(), null, configured.bucketOrNull(), configured.accessKeyIdOrNull(),
                    configured.secretAccessKeyOrNull(), PUBLIC_CONNECTIONS, ListingPhotoConfig.ACQUISITION_TIMEOUT,
                    ListingPhotoConfig.SOCKET_TIMEOUT));
        });
    }

    /** The private files a copy is made of, on a client whose calls end inside the lease of an attempt (spec 5.8). */
    @Bean
    PhotoVariantReadAdapter photoVariantReadAdapter(ListingPhotoSettings uploads) {
        return new PhotoVariantReadAdapter(switch (uploads.store()) {
            case NONE -> new UnconfiguredMediaObjectStore();
            case LOCAL -> new LocalMediaObjectStore(Path.of(uploads.localRootOrNull()));
            case S3 -> S3MediaObjectStore.createWithDeadline(
                    ListingPhotoConfig.s3Settings(uploads.s3(), PhotoCopyPolicy.PARALLEL_ATTEMPTS), PhotoCopyPolicy.CALL);
        }, PhotoCopyPolicy.CALL);
    }

    @Bean
    PublicPhotoSweepTimes publicPhotoSweepTimes() {
        return new PublicPhotoSweepTimes(AppClock.currentUTC());
    }

    @Bean
    ListingPublicPhotoScheduling listingPublicPhotoScheduling(
            PhotoPublicationSettings settings,
            @Value("${app.listing.public-media.worker.poll:5s}") Duration poll,
            @Value("${app.listing.public-media.sweep.start-delay:2m}") Duration sweepStartDelay,
            @Value("${app.listing.public-media.sweep.interval:1h}") Duration sweepInterval,
            ListingPhotoCopyJob copy, ListingPhotoCopyRemovalJob removal, ListingPublicPhotoSweepJob sweep) {
        return new ListingPublicPhotoScheduling(settings, poll, sweepStartDelay, sweepInterval, copy, removal, sweep);
    }

    /** Every refusal but the one that asks the database, in the order of spec 5.10. */
    static void check(PublicMedia configured, PrivateMedia others, boolean nonProduction) {
        checkPublication(configured, others);
        checkComplete(configured);
        checkAddresses(configured, nonProduction);
        checkApart(configured, others);
    }

    private static void checkPublication(PublicMedia configured, PrivateMedia others) {
        if (!configured.publicationEnabled()) {
            return;
        }
        if (configured.store() == StoreKind.NONE) {
            throw new IllegalStateException(PUBLICATION_ENABLED + " needs " + STORE);
        }
        if (others.listingStore() == StoreKind.NONE) {
            throw new IllegalStateException(PUBLICATION_ENABLED + " needs app.listing.media.store: the copies are made of"
                    + " the private photos");
        }
    }

    private static void checkComplete(PublicMedia configured) {
        if (configured.store() == StoreKind.NONE) {
            return;
        }
        if (configured.store() == StoreKind.LOCAL) {
            require(configured.localRootOrNull(), LOCAL_ROOT);
        } else {
            require(configured.endpointOrNull(), ENDPOINT);
            require(configured.bucketOrNull(), BUCKET);
            require(configured.accessKeyIdOrNull(), ACCESS_KEY_ID);
            require(configured.secretAccessKeyOrNull(), SECRET_ACCESS_KEY);
        }
        require(configured.baseUrlOrNull(), BASE_URL);
    }

    private static void checkAddresses(PublicMedia configured, boolean nonProduction) {
        boolean plainBaseUrl = configured.baseUrlOrNull() != null && isPlain(origin(configured.baseUrlOrNull()));
        boolean plainEndpoint = configured.endpointOrNull() != null && isPlain(endpoint(configured.endpointOrNull()));
        if (nonProduction) {
            return;
        }
        if (configured.store() == StoreKind.LOCAL) {
            throw new IllegalStateException(STORE + "=local is for dev, test and lan only");
        }
        if (plainEndpoint) {
            throw new IllegalStateException(ENDPOINT + HTTPS_ONLY);
        }
        if (plainBaseUrl) {
            throw new IllegalStateException(BASE_URL + HTTPS_ONLY);
        }
    }

    private static void checkApart(PublicMedia configured, PrivateMedia others) {
        if (others.buckets().stream().anyMatch(bucket -> bucket.equalsIgnoreCase(configured.bucketOrNull()))) {
            throw new IllegalStateException(BUCKET + " must differ from the private buckets of app.listing.media.s3 and"
                    + " app.survey.media.s3");
        }
        if (others.accessKeyIds().contains(Objects.requireNonNullElse(configured.accessKeyIdOrNull(), ""))) {
            throw new IllegalStateException(ACCESS_KEY_ID + " must differ from those of app.listing.media.s3 and"
                    + " app.survey.media.s3");
        }
        if (configured.localRootOrNull() != null) {
            Path root = absolute(configured.localRootOrNull());
            if (others.folders().stream().map(ListingPublicPhotoConfig::absolute)
                    .anyMatch(folder -> folder.startsWith(root) || root.startsWith(folder))) {
                throw new IllegalStateException(LOCAL_ROOT + " must be apart from local.root and spool-dir of"
                        + " app.listing.media and app.survey.media");
            }
        }
    }

    /** The scheme, the host and at most a port, and nothing else, not even the slash after them. */
    private static URI origin(String baseUrl) {
        URI uri = addressOrNull(baseUrl);
        if (uri == null || uri.getRawUserInfo() != null || !"".equals(uri.getRawPath()) || uri.getRawQuery() != null
                || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > MAX_PORT) {
            throw new IllegalStateException(BASE_URL + " must be an origin: http or https, a host and at most a port");
        }
        return uri;
    }

    private static URI endpoint(String endpoint) {
        URI uri = addressOrNull(endpoint);
        if (uri == null) {
            throw new IllegalStateException(ENDPOINT + " must be an http or https address");
        }
        return uri;
    }

    private static URI addressOrNull(String address) {
        try {
            URI uri = new URI(address);
            return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || isPlain(uri)) ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean isPlain(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme());
    }

    private static void require(String valueOrNull, String property) {
        if (valueOrNull == null) {
            throw new IllegalStateException(property + " is required with a store in " + STORE);
        }
    }

    private static List<String> present(String... valuesOrNull) {
        return Stream.of(valuesOrNull).filter(Objects::nonNull).toList();
    }

    private static Path absolute(String folder) {
        return Path.of(folder).toAbsolutePath().normalize();
    }

    private static StoreKind storeOf(String store) {
        return switch (store.strip().toLowerCase(Locale.ROOT)) {
            case "none", "" -> StoreKind.NONE;
            case "local" -> StoreKind.LOCAL;
            case "s3" -> StoreKind.S3;
            default -> throw new IllegalStateException(STORE + " must be none, local or s3");
        };
    }
}
