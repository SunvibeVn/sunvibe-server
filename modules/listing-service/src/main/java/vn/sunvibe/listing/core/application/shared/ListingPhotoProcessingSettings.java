package vn.sunvibe.listing.core.application.shared;

import java.time.Duration;

/**
 * The settings of the listing photos' scan, processing and sweep ({@code app.listing.media}; listing-publish E06-S12
 * spec 5.6), read and checked once at start-up. The time limits and attempts of a photo are no settings:
 * {@code PhotoProcessingPolicy} holds them.
 */
public record ListingPhotoProcessingSettings(boolean processingEnabled, ScannerKind scanner, String clamavHostOrNull,
                                             int clamavPort, Duration clamavTimeout, ProcessorKind processor,
                                             String processorHostOrNull, int processorPort,
                                             String processorVersionOrNull, Duration workerPoll,
                                             Duration sweepStartDelay, Duration sweepInterval) {

    /** What looks for malware: nothing, a test scanner (dev, test and lan only) or {@code clamd}. */
    public enum ScannerKind {
        NONE, STUB, CLAMAV
    }

    /** What makes the variants: nothing, or a processor in an isolated container of the listing's own. */
    public enum ProcessorKind {
        NONE, ISOLATED
    }

    /** The hosts are not printed. */
    @Override
    public String toString() {
        return "ListingPhotoProcessingSettings[processingEnabled=" + processingEnabled + ", scanner=" + scanner
                + ", processor=" + processor + ", workerPoll=" + workerPoll + ", sweepStartDelay=" + sweepStartDelay
                + ", sweepInterval=" + sweepInterval + "]";
    }
}
