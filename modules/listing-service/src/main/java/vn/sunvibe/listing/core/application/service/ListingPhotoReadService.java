package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoVariantUnknownException;
import vn.sunvibe.listing.core.application.query.PhotoReadView;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoReadUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the staff read of a photo's image (ADR-011 decision 2; listing-publish E06-S13 spec 4.2,
 * 5.6), in four steps: the photo behind the listing's scope, a place among the reads, the budget of the hour, the store.
 * Nothing is cached: every read asks for the scope and the photo again.
 *
 * <p>It is not transactional on purpose (ADR-011): the photo and the budget are two short transactions, and none is open
 * while the store is asked or while bytes move. The key comes from the recorded copy, never from the request. The place is
 * given back on every way out; with an opened image it goes to the caller.
 */
@Service
public class ListingPhotoReadService implements ListingPhotoReadUseCase {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoReadService.class);

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");
    private static final Duration NO_PROGRESS_LIMIT = Duration.ofSeconds(30);

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final AdvertisingRightPort rights;
    private final ListingPhotoReadCountDomainRepository readCounts;
    private final PhotoReadSlots slots;
    private final ListingPhotoStorePort store;
    private final ListingPhotoSettings settings;
    private final PhotoHealthProbes probes;
    /** One snapshot for the scope, the photo and its copies. */
    private final TransactionTemplate reading;
    /** READ COMMITTED: a count waits for another read of the user and goes on from it. */
    private final TransactionTemplate counting;
    private final InstantSource clock;

    @Autowired
    public ListingPhotoReadService(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                                   AdvertisingRightPort rights, ListingPhotoReadCountDomainRepository readCounts,
                                   PhotoReadSlots slots, ListingPhotoStorePort store, ListingPhotoSettings settings,
                                   PhotoHealthProbes probes, TransactionTemplate transactions) {
        this(listings, photos, rights, readCounts, slots, store, settings, probes, transactions, AppClock::currentUTC);
    }

    /** The clock is a seam of the tests; production uses {@link AppClock}. */
    public ListingPhotoReadService(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                                   AdvertisingRightPort rights, ListingPhotoReadCountDomainRepository readCounts,
                                   PhotoReadSlots slots, ListingPhotoStorePort store, ListingPhotoSettings settings,
                                   PhotoHealthProbes probes, TransactionTemplate transactions, InstantSource clock) {
        this.listings = listings;
        this.photos = photos;
        this.rights = rights;
        this.readCounts = readCounts;
        this.slots = slots;
        this.store = store;
        this.settings = settings;
        this.probes = probes;
        this.reading = new TransactionTemplate(transactions.getTransactionManager());
        this.reading.setReadOnly(true);
        this.reading.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.counting = new TransactionTemplate(transactions.getTransactionManager());
        this.counting.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Override
    public void requireServing() {
        if (!settings.servingEnabled()) {
            throw new ListingPhotoRefusedException(Reason.MEDIA_SERVING_DISABLED);
        }
    }

    @Override
    public PhotoReadView open(String listingId, String photoId, String variant, ListingViewer viewer) {
        requireWellFormed(listingId);
        requireWellFormed(photoId);
        Image image = Image.of(variant);
        Instant now = now();
        String key = reading.execute(status -> keyOf(listingId, photoId, image, viewer, now));

        PhotoReadSlots.Slot slot = slots.take(viewer.userId());
        PhotoReadView opened = null;
        try {
            countRead(image, viewer.userId());
            OpenedPhotoVariant content = openContent(photoId, image, key);
            opened = new PhotoReadView(photoId, content, NO_PROGRESS_LIMIT, now().plus(image.timeLimit), slot);
            return opened;
        } finally {
            if (opened == null) {
                slot.close();
            }
        }
    }

    /** Spec 4.2 rows 5 and 6: one answer for everything out of scope, before the photo's state is looked at. */
    private String keyOf(String listingId, String photoId, Image image, ListingViewer viewer, Instant now) {
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        // listing BR-5, BR-16: reviewers and managers read every listing, a SALE only while the current assignee
        if (!ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(),
                assigneeOf(row.agreementId(), now))) {
            throw new ListingNotFoundException();
        }
        ListingPhoto photo = photos.findHeld(listingId, photoId).orElseThrow(ListingNotFoundException::new);
        if (photo.status() != PhotoStatus.READY) {
            throw new ListingPhotoRefusedException(Reason.MEDIA_NOT_AVAILABLE);
        }
        StoredVariant copy = photos.findVariantKeysOf(List.of(photoId)).stream()
                .filter(stored -> stored.kind() == image.kind)
                .max(Comparator.comparingInt(StoredVariant::attempt))
                .orElseThrow(() -> new ListingPhotoRefusedException(Reason.MEDIA_NOT_AVAILABLE));
        return PhotoObjectKeys.variant(copy.photoId(), copy.attempt(), copy.kind());
    }

    /** The budget of the user, the image and the clock hour; the first refusal of the hour leaves one line. */
    private void countRead(Image image, String userId) {
        Instant now = now();
        Instant hour = now.truncatedTo(ChronoUnit.HOURS);
        String kind = image.kind.name();
        Counted counted = counting.execute(status -> {
            if (readCounts.count(userId, kind, hour, image.readsPerHour)) {
                return Counted.YES;
            }
            return readCounts.markRefused(userId, kind, hour, now) ? Counted.REFUSED_FIRST : Counted.REFUSED_AGAIN;
        });
        if (counted == Counted.YES) {
            return;
        }
        if (counted == Counted.REFUSED_FIRST) {
            log.warn("User {} has read {} {} images of listing photos in this hour and gets no more", userId,
                    image.readsPerHour, kind);
        }
        throw new PhotoRateLimitedException("budget", secondsUntil(hour.plus(1, ChronoUnit.HOURS), now));
    }

    private OpenedPhotoVariant openContent(String photoId, Image image, String key) {
        try {
            return store.openVariant(key).orElseThrow(() -> {
                log.error("The {} image of listing photo {} is recorded and not in the store", image.kind, photoId);
                return new ListingPhotoRefusedException(Reason.MEDIA_NOT_AVAILABLE);
            });
        } catch (PhotoStoreUnavailableException e) {
            probes.failed(PhotoPauseReason.STORE, now());
            throw e;
        }
    }

    /** The current assignee of the agreement's basis lead; null when unassigned or E05 no longer returns a standing. */
    private String assigneeOf(String agreementId, Instant now) {
        return rights.standings(List.of(agreementId), now).stream()
                .filter(standing -> agreementId.equals(standing.agreementId()))
                .findFirst()
                .map(AgreementStandingFacts::basisLeadAssigneeIdOrNull)
                .orElse(null);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** The whole seconds after which that time has come. */
    private static long secondsUntil(Instant end, Instant now) {
        return Duration.between(now, end).plusSeconds(1).minusNanos(1).toSeconds();
    }

    /** A malformed id answers as an unknown one, before any read. */
    private static void requireWellFormed(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new ListingNotFoundException();
        }
    }

    private enum Counted {
        YES, REFUSED_FIRST, REFUSED_AGAIN
    }

    /** The three images as a path names them, with the bounds of ADR-011 decision 2 (spec 3.8). */
    private enum Image {
        THUMBNAIL("thumbnail", VariantKind.THUMBNAIL, 6_000, Duration.ofMinutes(1)),
        PREVIEW("preview", VariantKind.PREVIEW, 1_200, Duration.ofMinutes(1)),
        FULL("full", VariantKind.FULL, 600, Duration.ofMinutes(5));

        private final String word;
        private final VariantKind kind;
        private final int readsPerHour;
        /** For the whole read. */
        private final Duration timeLimit;

        Image(String word, VariantKind kind, int readsPerHour, Duration timeLimit) {
            this.word = word;
            this.kind = kind;
            this.readsPerHour = readsPerHour;
            this.timeLimit = timeLimit;
        }

        private static Image of(String word) {
            for (Image image : values()) {
                if (image.word.equals(word)) {
                    return image;
                }
            }
            throw new PhotoVariantUnknownException();
        }
    }
}
