package vn.sunvibe.listing.core.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoProcessingJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoSweepJob;
import vn.sunvibe.media.processor.ImageNormalizer;
import vn.sunvibe.media.processor.IsolatedProcessorClient;
import vn.sunvibe.media.scan.ClamAvScanner;
import vn.sunvibe.media.scan.MalwareScanner;
import vn.sunvibe.media.scan.StubMalwareScanner;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The settings of the listing photos' scan and processing and the clients made from them (listing-publish E06-S12 spec
 * 5.6), read and checked once at start-up. Processing without a store, a scanner or a processor stops the start-up.
 * Outside the dev, test and lan profiles so do the test scanner, uploads whose photos nothing checks, and the processor
 * survey uses (ADR-013 decision 2: listing has its own). The message names the property and never the value.
 *
 * <p>{@link ListingPhotoClients} is the only bean of the clients: survey injects the library's types, and an instance of
 * listing's must not reach it. Survey's settings are read as plain texts, with no dependency on its classes (ADR-009).
 */
@Configuration
public class ListingPhotoProcessingConfig {

    static final Duration CONNECT_AND_DETECT = Duration.ofSeconds(30);
    static final Duration NORMALIZE = Duration.ofSeconds(130);

    /** What {@code listing_photo_variants.processor_version} accepts. */
    private static final Pattern PROCESSOR_VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:@/+-]{0,99}");
    private static final String PREFIX = "app.listing.media.";
    private static final String PROCESSING_ENABLED = PREFIX + "processing-enabled";
    private static final String SCANNER = PREFIX + "scanner";
    private static final String CLAMAV_HOST = PREFIX + "clamav.host";
    private static final String PROCESSOR_KIND = PREFIX + "processor.kind";
    private static final String PROCESSOR_HOST = PREFIX + "processor.host";
    private static final String PROCESSOR_PORT = PREFIX + "processor.port";
    private static final String PROCESSOR_VERSION_NAME = PREFIX + "processor.version";

    /** The processor of the survey photos, each a text of {@code app.survey.media.processor}, blank for none. */
    record SurveyProcessor(String kind, String host, String port) {
    }

    @Bean
    ListingPhotoProcessingSettings listingPhotoProcessingSettings(
            Environment environment,
            ListingPhotoSettings uploads,
            @Value("${app.listing.media.processing-enabled:false}") boolean processingEnabled,
            @Value("${app.listing.media.scanner:none}") String scanner,
            @Value("${app.listing.media.clamav.host:}") String clamavHost,
            @Value("${app.listing.media.clamav.port:3310}") int clamavPort,
            @Value("${app.listing.media.clamav.timeout:30s}") Duration clamavTimeout,
            @Value("${app.listing.media.processor.kind:none}") String processor,
            @Value("${app.listing.media.processor.host:}") String processorHost,
            @Value("${app.listing.media.processor.port:7300}") int processorPort,
            @Value("${app.listing.media.processor.version:}") String processorVersion,
            @Value("${app.listing.media.worker.poll:5s}") Duration workerPoll,
            @Value("${app.listing.media.sweep.start-delay:10s}") Duration sweepStartDelay,
            @Value("${app.listing.media.sweep.interval:5m}") Duration sweepInterval,
            @Value("${app.survey.media.processor.kind:}") String surveyKind,
            @Value("${app.survey.media.processor.host:}") String surveyHost,
            @Value("${app.survey.media.processor.port:}") String surveyPort) {
        ListingPhotoProcessingSettings configured = new ListingPhotoProcessingSettings(processingEnabled,
                scannerOf(scanner), ListingPhotoConfig.textOrNull(clamavHost), clamavPort, clamavTimeout,
                processorOf(processor), ListingPhotoConfig.textOrNull(processorHost), processorPort,
                ListingPhotoConfig.textOrNull(processorVersion), workerPoll, sweepStartDelay, sweepInterval);
        return settingsOf(configured, uploads,
                new SurveyProcessor(surveyKind.strip(), surveyHost.strip(), surveyPort.strip()),
                ListingPhotoConfig.isNonProduction(environment.getActiveProfiles()));
    }

    @Bean
    ListingPhotoClients listingPhotoClients(ListingPhotoSettings uploads, ListingPhotoProcessingSettings settings) {
        MediaObjectStore store = ListingPhotoConfig.storeOf(uploads, ListingPhotoConfig.PROCESSING_CONNECTIONS);
        if (!settings.processingEnabled()) {
            return new ListingPhotoClients(store, null, null);
        }
        return new ListingPhotoClients(store, newScanner(settings), newNormalizer(settings));
    }

    @Bean
    ListingPhotoScheduling listingPhotoScheduling(ListingPhotoSettings uploads, ListingPhotoProcessingSettings settings,
                                                  ListingPhotoProcessingJob run, ListingPhotoSweepJob sweep) {
        return new ListingPhotoScheduling(uploads, settings, run, sweep);
    }

    /** The configured settings when nothing refuses them. */
    static ListingPhotoProcessingSettings settingsOf(ListingPhotoProcessingSettings configured,
                                                     ListingPhotoSettings uploads, SurveyProcessor survey,
                                                     boolean nonProduction) {
        if (configured.processingEnabled()) {
            checkNeeds(configured, uploads);
        }
        if (!nonProduction) {
            checkProduction(configured, uploads, survey);
        }
        return configured;
    }

    private static void checkNeeds(ListingPhotoProcessingSettings configured, ListingPhotoSettings uploads) {
        if (uploads.store() == StoreKind.NONE) {
            throw new IllegalStateException(PROCESSING_ENABLED + " needs " + PREFIX + "store");
        }
        if (configured.scanner() == ScannerKind.NONE) {
            throw new IllegalStateException(PROCESSING_ENABLED + " needs " + SCANNER);
        }
        if (configured.scanner() == ScannerKind.CLAMAV && configured.clamavHostOrNull() == null) {
            throw new IllegalStateException(CLAMAV_HOST + " is required with " + SCANNER + "=clamav");
        }
        if (configured.processor() == ProcessorKind.NONE) {
            throw new IllegalStateException(PROCESSING_ENABLED + " needs " + PROCESSOR_KIND);
        }
        if (configured.processorHostOrNull() == null) {
            throw new IllegalStateException(PROCESSOR_HOST + " is required with " + PROCESSOR_KIND + "=isolated");
        }
        String version = configured.processorVersionOrNull();
        if (version == null || !PROCESSOR_VERSION.matcher(version).matches()) {
            throw new IllegalStateException(PROCESSOR_VERSION_NAME + " must name the processing image: 1 to 100 letters,"
                    + " digits and . _ : @ / + -, the first a letter or a digit");
        }
    }

    private static void checkProduction(ListingPhotoProcessingSettings configured, ListingPhotoSettings uploads,
                                        SurveyProcessor survey) {
        if (configured.scanner() == ScannerKind.STUB) {
            throw new IllegalStateException(SCANNER + "=stub is for dev, test and lan only");
        }
        if (uploads.uploadEnabled() && !configured.processingEnabled()) {
            throw new IllegalStateException(PREFIX + "upload-enabled needs " + PROCESSING_ENABLED
                    + " outside dev, test and lan");
        }
        if (configured.processor() == ProcessorKind.ISOLATED
                && survey.kind().equalsIgnoreCase(ProcessorKind.ISOLATED.name())
                && survey.host().equalsIgnoreCase(configured.processorHostOrNull())
                && survey.port().equals(String.valueOf(configured.processorPort()))) {
            throw new IllegalStateException(PROCESSOR_HOST + " and " + PROCESSOR_PORT
                    + " must name another processor than app.survey.media.processor outside dev, test and lan");
        }
    }

    private static MalwareScanner newScanner(ListingPhotoProcessingSettings settings) {
        return switch (settings.scanner()) {
            case STUB -> new StubMalwareScanner(AppClock::currentUTC);
            case CLAMAV -> new ClamAvScanner(settings.clamavHostOrNull(), settings.clamavPort(), null,
                    settings.clamavTimeout());
            case NONE -> throw new IllegalStateException(PROCESSING_ENABLED + " needs " + SCANNER);
        };
    }

    private static ImageNormalizer newNormalizer(ListingPhotoProcessingSettings settings) {
        return new IsolatedProcessorClient(settings.processorHostOrNull(), settings.processorPort(),
                settings.processorVersionOrNull(), CONNECT_AND_DETECT, NORMALIZE);
    }

    private static ScannerKind scannerOf(String scanner) {
        return switch (scanner.strip().toLowerCase(Locale.ROOT)) {
            case "none", "" -> ScannerKind.NONE;
            case "stub" -> ScannerKind.STUB;
            case "clamav" -> ScannerKind.CLAMAV;
            default -> throw new IllegalStateException(SCANNER + " must be none, stub or clamav");
        };
    }

    private static ProcessorKind processorOf(String processor) {
        return switch (processor.strip().toLowerCase(Locale.ROOT)) {
            case "none", "" -> ProcessorKind.NONE;
            case "isolated" -> ProcessorKind.ISOLATED;
            default -> throw new IllegalStateException(PROCESSOR_KIND + " must be none or isolated");
        };
    }
}
