package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoSweepPort;
import vn.sunvibe.listing.core.application.usecase.ListingPublicPhotoSweepUseCase;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Use Case Implementation - the sweep of the public photo store (listing-publish E06-S14 spec 5.10, 5.11; ADR-013 decision
 * 7 and its amendment, points 3 and 7). Page by page it lists the keys, reads the records of their copies after that, and
 * deletes every object but those of a live copy and of an attempt under a valid lease. An object that no record explains
 * should not exist, and nobody else would ever come back to its address: so the sweep itself asks until it answers 404, and
 * tells operations.
 *
 * <p>It is not transactional on purpose: a lapsed attempt and each listing are short transactions of their own, and none is
 * open while the store or the image host is asked. Two instances may sweep at once, because every step is a guarded update
 * or a delete that may find nothing. Logs hold counts, fixed codes and a photo's id, never a key: it is an address.
 */
@Service
public class ListingPublicPhotoSweepService implements ListingPublicPhotoSweepUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPublicPhotoSweepService.class);

    private static final int LISTINGS_PER_READ = 100;
    private static final int ADDRESSES_PER_QUESTION = 10;
    private static final int NOT_FOUND = 404;

    private final ListingPhotoCopyDomainRepository copies;
    private final PhotoCopySteps steps;
    private final PhotoPublicationSettings settings;
    private final PublicPhotoSweepPort publicFiles;
    private final ImageHostPort imageHost;
    private final PublicPhotoSweepTimes times;
    private final CommandTransaction commands;
    private final InstantSource clock;

    @Autowired
    public ListingPublicPhotoSweepService(ListingPhotoCopyDomainRepository copies, PhotoCopySteps steps,
                                          PhotoPublicationSettings settings, PublicPhotoSweepPort publicFiles,
                                          ImageHostPort imageHost, PublicPhotoSweepTimes times,
                                          CommandTransaction commands) {
        this(copies, steps, settings, publicFiles, imageHost, times, commands, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    ListingPublicPhotoSweepService(ListingPhotoCopyDomainRepository copies, PhotoCopySteps steps,
                                   PhotoPublicationSettings settings, PublicPhotoSweepPort publicFiles,
                                   ImageHostPort imageHost, PublicPhotoSweepTimes times, CommandTransaction commands,
                                   InstantSource clock) {
        this.copies = copies;
        this.steps = steps;
        this.settings = settings;
        this.publicFiles = publicFiles;
        this.imageHost = imageHost;
        this.times = times;
        this.commands = commands;
        this.clock = clock;
    }

    /** Only a run that came to the end of the list counts for the check of its age (spec 5.4). */
    @Override
    public void sweep() {
        Run run = new Run();
        Optional<PhotoCopyErrorCode> failure = failureOf(run);
        run.report();
        if (failure.isPresent()) {
            log.error("LISTING_PUBLIC_PHOTO_SWEEP_FAILED code={}", failure.get());
            return;
        }
        times.finished(now());
        log.info("LISTING_PUBLIC_PHOTO_SWEEP deleted={} listed={}", run.deleted, run.listed);
    }

    /** What ended the run early; this is its boundary, so any error is caught. */
    private Optional<PhotoCopyErrorCode> failureOf(Run run) {
        try {
            if (!settings.publicationEnabled()) {
                run.convergeEveryListing();
            }
            run.goThroughAllPages();
            return Optional.empty();
        } catch (PhotoStoreUnavailableException e) {
            return Optional.of(PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE);
        } catch (RuntimeException e) {
            log.warn("The sweep of the public photo store broke off ({})", e.getClass().getSimpleName());
            return Optional.of(PhotoCopyErrorCode.UNEXPECTED);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** One sweep and what it did. */
    private final class Run {

        private int listingsBusy;
        /** Whose last attempt had lapsed: they wait for an operator now. */
        private final List<String> failedPhotoIds = new ArrayList<>();
        private int listed;
        private int deleted;
        private int unrecorded;
        private int foreign;
        private int stillPublic;

        /** Spec 5.10. One held row must not keep the photos of the other listings public, so it is passed over. */
        private void convergeEveryListing() {
            List<String> listingIds = copies.findListingsWithActiveCopies(null, LISTINGS_PER_READ);
            while (!listingIds.isEmpty()) {
                for (String listingId : listingIds) {
                    try {
                        commands.run("listing photo copy sweep", Isolation.READ_COMMITTED, () -> {
                            steps.converge(listingId, now(), null);
                            return null;
                        });
                    } catch (ChangeInProgressException e) {
                        listingsBusy++;
                    }
                }
                listingIds = copies.findListingsWithActiveCopies(listingIds.getLast(), LISTINGS_PER_READ);
            }
        }

        private void goThroughAllPages() {
            String afterOrNull = null;
            do {
                PublicPhotoSweepPort.KeyPage page = publicFiles.list(afterOrNull, PhotoCopyPolicy.CALL);
                listed += page.keys().size();
                sweep(page.keys());
                afterOrNull = page.truncated() && !page.keys().isEmpty() ? page.keys().getLast() : null;
            } while (afterOrNull != null);
        }

        private void sweep(List<String> keys) {
            Map<String, PhotoCopy> records = recordsOf(keys);
            List<String> underRemoval = new ArrayList<>();
            List<String> unexplained = new ArrayList<>();
            int foreignHere = 0;
            for (String key : keys) {
                Optional<String> imageId = PhotoCopy.imageIdOf(key);
                PhotoCopy record = imageId.map(records::get).orElse(null);
                if (record == null || record.state() == PhotoCopyState.GONE) {
                    unexplained.add(key);
                    foreignHere += imageId.isEmpty() ? 1 : 0;
                } else if (record.state() == PhotoCopyState.REMOVING) {
                    underRemoval.add(key);
                }
            }
            List<String> leaving = Stream.of(underRemoval, unexplained).flatMap(List::stream).toList();
            if (leaving.isEmpty()) {
                return;
            }
            publicFiles.delete(leaving, PhotoCopyPolicy.CALL);
            deleted += leaving.size();
            foreign += foreignHere;
            unrecorded += unexplained.size() - foreignHere;
            // The path that removes such a copy purges and asks again, so nothing is lost when this purge fails
            groups(underRemoval, ImageHostPort.MAX_KEYS_PER_PURGE).forEach(this::purge);
            stillPublic += leftAfterPurge(leftAfterPurge(unexplained)).size();
        }

        /**
         * The copies the keys belong to, as they are after the list. A lapsed attempt goes the way of a failed one first; what
         * became of it is read again, because it may have gone live, or its listing may be held, and then its files stay.
         */
        private Map<String, PhotoCopy> recordsOf(List<String> keys) {
            List<String> imageIds = keys.stream().map(PhotoCopy::imageIdOf).flatMap(Optional::stream).distinct().toList();
            List<PhotoCopy> found = copies.findByImageIds(imageIds);
            Instant now = now();
            List<PhotoCopy> lapsed = found.stream()
                    .filter(copy -> copy.state() == PhotoCopyState.COPYING && copy.leaseEnded(now)).toList();
            lapsed.forEach(this::endLapsed);
            return (lapsed.isEmpty() ? found : copies.findByImageIds(imageIds)).stream()
                    .collect(Collectors.toMap(PhotoCopy::imageId, Function.identity()));
        }

        private void endLapsed(PhotoCopy attempt) {
            log.warn("LISTING_PHOTO_COPY_ATTEMPT_FAILED photoId={} code={} attempt={}", attempt.photoId(),
                    PhotoCopyErrorCode.LEASE_ENDED, attempt.attemptNo());
            try {
                if (commands.run("listing photo copy failure", Isolation.READ_COMMITTED,
                        () -> steps.fail(attempt, PhotoCopyErrorCode.LEASE_ENDED, now()))) {
                    failedPhotoIds.add(attempt.photoId());
                }
            } catch (ChangeInProgressException e) {
                log.warn("The lapsed attempt of listing photo {} is left to the due work", attempt.photoId());
            }
        }

        /** The keys whose address was not purged, or answers something else than 404 after it. */
        private List<String> leftAfterPurge(List<String> keys) {
            List<String> purged = new ArrayList<>();
            for (List<String> group : groups(keys, ImageHostPort.MAX_KEYS_PER_PURGE)) {
                if (purge(group)) {
                    purged.addAll(group);
                }
            }
            Set<String> gone = new HashSet<>();
            groups(purged, ADDRESSES_PER_QUESTION).forEach(group -> gone.addAll(goneOf(group)));
            return keys.stream().filter(key -> !gone.contains(key)).toList();
        }

        private boolean purge(List<String> keys) {
            try {
                imageHost.purge(keys, PhotoCopyPolicy.CALL);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }

        private List<String> goneOf(List<String> keys) {
            try {
                Map<String, Integer> statuses = imageHost.statuses(keys, PhotoCopyPolicy.CALL);
                return keys.stream().filter(key -> statuses.getOrDefault(key, ImageHostPort.NO_ANSWER) == NOT_FOUND)
                        .toList();
            } catch (RuntimeException e) {
                return List.of();
            }
        }

        /** Also after a run that ended early: what it deleted is in no list any more, so no later run can tell. */
        private void report() {
            error("LISTINGS_BUSY", listingsBusy);
            if (!failedPhotoIds.isEmpty()) {
                log.error("LISTING_PHOTO_COPIES_FAILED code={} photos={} firstPhotoId={}", PhotoCopyErrorCode.LEASE_ENDED,
                        failedPhotoIds.size(), failedPhotoIds.getFirst());
            }
            error("UNRECORDED", unrecorded);
            error("FOREIGN_KEYS", foreign);
            error("STILL_PUBLIC", stillPublic);
        }

        private void error(String finding, int count) {
            if (count > 0) {
                log.error("LISTING_PUBLIC_PHOTO_SWEEP_{} count={}", finding, count);
            }
        }
    }

    private static List<List<String>> groups(List<String> keys, int size) {
        return IntStream.iterate(0, from -> from < keys.size(), from -> from + size)
                .mapToObj(from -> keys.subList(from, Math.min(from + size, keys.size()))).toList();
    }
}
