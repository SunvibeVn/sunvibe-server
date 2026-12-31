package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoRemovalUseCase;
import vn.sunvibe.listing.core.application.usecase.PhotoRemovalFailedException;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Use Case Implementation - one delivery of the removal of public photo copies (listing-publish E06-S14 spec 5.7). It is not
 * transactional on purpose: the store and the image host are asked with no transaction open, and what came of it is written
 * in a short one. All calls share one deadline, so a slow store ends the delivery before the outbox does. A copy is gone
 * only when each of its addresses answered 404; anything else is recorded, logged and thrown, and the outbox tries again.
 */
@Service
public class ListingPhotoRemovalService implements ListingPhotoRemovalUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoRemovalService.class);

    private static final int NOT_FOUND = 404;

    private final ListingPhotoCopyDomainRepository copies;
    private final PublicPhotoDeletePort publicFiles;
    private final ImageHostPort imageHost;
    private final EventOutboxPort outbox;
    private final TransactionTemplate transactions;
    private final InstantSource clock;
    private final LongSupplier nanoTime;

    @Autowired
    public ListingPhotoRemovalService(ListingPhotoCopyDomainRepository copies, PublicPhotoDeletePort publicFiles,
                                      ImageHostPort imageHost, EventOutboxPort outbox, TransactionTemplate transactions) {
        this(copies, publicFiles, imageHost, outbox, transactions, AppClock::currentUTC, System::nanoTime);
    }

    /** Both clocks are a seam of the tests: the one gives the time that is stored, the other measures the calls. */
    ListingPhotoRemovalService(ListingPhotoCopyDomainRepository copies, PublicPhotoDeletePort publicFiles,
                               ImageHostPort imageHost, EventOutboxPort outbox, TransactionTemplate transactions,
                               InstantSource clock, LongSupplier nanoTime) {
        this.copies = copies;
        this.publicFiles = publicFiles;
        this.imageHost = imageHost;
        this.outbox = outbox;
        this.transactions = transactions;
        this.clock = clock;
        this.nanoTime = nanoTime;
    }

    @Override
    public void removeCopies(String listingId) {
        long endsAt = nanoTime.getAsLong() + PhotoCopyPolicy.REMOVAL_TIME.toNanos();
        List<PhotoCopy> leaving = copies.findLiveRemovals(listingId, PhotoCopyPolicy.COPIES_PER_REMOVAL);
        if (leaving.isEmpty()) {
            return;
        }
        List<String> keys = leaving.stream().flatMap(copy -> PhotoCopy.keysOf(copy.imageId()).stream()).toList();
        Map<String, Integer> statuses = new HashMap<>();
        Optional<PhotoCopyErrorCode> failure = failureOf(PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE, endsAt,
                left -> publicFiles.delete(keys, left))
                .or(() -> failureOf(PhotoCopyErrorCode.PURGE_FAILED, endsAt, left -> imageHost.purge(keys, left)))
                .or(() -> failureOf(PhotoCopyErrorCode.STILL_PUBLIC, endsAt,
                        left -> statuses.putAll(imageHost.statuses(keys, left))));
        if (failure.isPresent()) {
            throw failed(leaving, failure.get());
        }
        List<PhotoCopy> stillPublic = leaving.stream().filter(copy -> !PhotoCopy.keysOf(copy.imageId()).stream()
                .allMatch(key -> statuses.getOrDefault(key, ImageHostPort.NO_ANSWER) == NOT_FOUND)).toList();
        if (!stillPublic.isEmpty()) {
            throw failed(stillPublic, PhotoCopyErrorCode.STILL_PUBLIC);
        }
        transactions.executeWithoutResult(status -> {
            copies.markGone(imageIdsOf(leaving), clock.instant().truncatedTo(ChronoUnit.MICROS));
            if (copies.hasLiveRemovals(listingId)) {
                outbox.append(ListingPhotoRemovalEvent.now(listingId));
            }
        });
    }

    /**
     * The code when the call failed, or when no time was left to make it. A call gets all that is left, which is always less
     * than the limit a port sets for one call.
     */
    private Optional<PhotoCopyErrorCode> failureOf(PhotoCopyErrorCode code, long endsAt, Consumer<Duration> call) {
        Duration left = Duration.ofNanos(endsAt - nanoTime.getAsLong());
        if (!left.isPositive()) {
            return Optional.of(code);
        }
        try {
            call.accept(left);
            return Optional.empty();
        } catch (PhotoStoreUnavailableException | ImageHostUnavailableException e) {
            return Optional.of(code);
        } catch (RuntimeException e) {
            return Optional.of(PhotoCopyErrorCode.UNEXPECTED);
        }
    }

    /** Counted with the copies it concerns, so that only the first failure of a copy alerts (spec 5.13). */
    private PhotoRemovalFailedException failed(List<PhotoCopy> concerned, PhotoCopyErrorCode code) {
        transactions.executeWithoutResult(status -> copies.recordRemovalFailure(imageIdsOf(concerned), code));
        concerned.forEach(copy -> log.atLevel(copy.removalFailures() == 0 ? Level.ERROR : Level.WARN)
                .log("LISTING_PHOTO_COPY_REMOVAL_FAILED photoId={} code={}", copy.photoId(), code));
        return new PhotoRemovalFailedException(code);
    }

    private static List<String> imageIdsOf(List<PhotoCopy> leaving) {
        return leaving.stream().map(PhotoCopy::imageId).toList();
    }
}
