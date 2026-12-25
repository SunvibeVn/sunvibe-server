package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoProcessingPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.ListedObject;
import vn.sunvibe.media.store.MediaObjectStore.ObjectPage;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The safety stop of the sweep's media step (SV-396), with the rules survey's stop has (SV-213). Behind an empty or
 * wrongly restored database every good copy looks like one that nothing names, and the store keeps no versions (ADR-011
 * decision 1), so such a delete is final. In a sound database a copy without a row is a rare left-over, never most of
 * what is stored: when more than half of the newest copies have none, the sweep deletes no copy.
 *
 * <p>The share is taken of the photos of the last 48 hours together and of each listed page: ids sort by their time, so a
 * database restored to an earlier hour shows on the last pages first. Two quiet days hold too few copies to judge by, so
 * the look goes further back until there are enough; below that sample there is no evidence, and the left-overs go. Half
 * or less is not recognised as a wrong database.
 *
 * <p>Sources are not judged. ADR-011 decision 5 wants each gone within the hour, and one of 55 minutes is used by nobody
 * any more, whatever the database says.
 */
@Component
public class ListingPhotoOrphanGuard {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoOrphanGuard.class);

    static final int KEYS_PER_PAGE = 1_000;
    /** How far back the sweep's media step looks, so that its cost does not grow with the bucket. */
    static final Duration MEDIA_WINDOW = Duration.ofHours(48);
    /** Doublings of a window that holds too few copies: back over more than ten years. */
    private static final int WIDENINGS = 11;

    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoClients clients;
    private final boolean force;

    public ListingPhotoOrphanGuard(ListingPhotoDomainRepository photos, ListingPhotoClients clients,
                                   @Value("${app.listing.media.delete-orphans-force:false}") boolean force) {
        this.photos = photos;
        this.clients = clients;
        this.force = force;
        if (force) {
            log.warn("app.listing.media.delete-orphans-force is on: the safety stop of the listing photos' sweep is off");
        }
    }

    /**
     * Whether no copy may be deleted now. It reads the store and the rows itself, up to the newest photo, however few
     * pages the sweep takes at a time; an answer that does not come is the caller's failure, never a "no". The log holds
     * counts only.
     */
    boolean stops(Instant now) {
        Share share = new Share();
        Duration back = MEDIA_WINDOW;
        String start = PhotoObjectKeys.firstIdOf(now.minus(back));
        read(share, start, null, now);
        for (int widened = 0; widened < WIDENINGS && PhotoProcessingPolicy.tooFewToJudge(share.copies); widened++) {
            String end = start;
            back = back.multipliedBy(2);
            start = PhotoObjectKeys.firstIdOf(now.minus(back));
            read(share, start, end, now);
        }
        if (!share.abnormal()) {
            return false;
        }
        if (force) {
            log.warn("The safety stop of the listing photos' sweep is off (app.listing.media.delete-orphans-force): {} of"
                    + " {} copies have no row and may be deleted", share.unnamed, share.copies);
            return false;
        }
        log.error("The sweep of the listing photos deletes no copy: {} of {} have no row (an empty or wrongly restored"
                + " database?)", share.unnamed, share.copies);
        return true;
    }

    /** The copies of a page that are old enough to be judged, by their key. */
    static Map<String, StoredVariant> oldCopies(List<ListedObject> objects, Instant now) {
        Instant bound = now.minus(PhotoProcessingPolicy.ORPHAN_VARIANT_AGE);
        Map<String, StoredVariant> old = new LinkedHashMap<>();
        for (ListedObject object : objects) {
            if (object.lastModified() != null && !object.lastModified().isAfter(bound)) {
                PhotoObjectKeys.variantOf(object.key()).ifPresent(copy -> old.put(object.key(), copy));
            }
        }
        return old;
    }

    /** Those of the copies that no row names now. */
    Map<String, StoredVariant> unnamed(Map<String, StoredVariant> copies) {
        Set<StoredVariant> recorded = photos.findVariantKeysOf(
                copies.values().stream().map(StoredVariant::photoId).distinct().toList());
        Map<String, StoredVariant> unnamed = new LinkedHashMap<>(copies);
        unnamed.values().removeAll(recorded);
        return unnamed;
    }

    /** Adds the pages after the one key and before the other; to the end of the bucket without a second one. */
    private void read(Share share, String after, String beforeOrNull, Instant now) {
        String next = after;
        while (next != null) {
            ObjectPage page = clients.store().list(Bucket.MEDIA, "", next, KEYS_PER_PAGE);
            List<ListedObject> within = beforeOrNull == null ? page.objects()
                    : page.objects().stream().filter(object -> object.key().compareTo(beforeOrNull) <= 0).toList();
            Map<String, StoredVariant> copies = oldCopies(within, now);
            share.add(copies.size(), unnamed(copies).size());
            next = within.size() < page.objects().size() ? null : lastKeyOrNull(page);
        }
    }

    /** Where the next page starts; null when this one was the last. */
    static String lastKeyOrNull(ObjectPage listed) {
        return listed.truncated() && !listed.objects().isEmpty() ? listed.objects().getLast().key() : null;
    }

    /** The copies of the pages added so far, and how many of them no row names. */
    private static final class Share {

        private int copies;
        private int unnamed;
        private boolean abnormalPage;

        private void add(int copies, int unnamed) {
            this.copies += copies;
            this.unnamed += unnamed;
            abnormalPage |= PhotoProcessingPolicy.tooManyUnnamed(unnamed, copies);
        }

        private boolean abnormal() {
            return abnormalPage || PhotoProcessingPolicy.tooManyUnnamed(unnamed, copies);
        }
    }
}
