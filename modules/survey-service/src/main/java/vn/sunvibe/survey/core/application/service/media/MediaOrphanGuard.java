package vn.sunvibe.survey.core.application.service.media;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.ListedObject;
import vn.sunvibe.media.store.MediaObjectStore.ObjectPage;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.survey.core.domain.model.media.SurveyMediaId;
import vn.sunvibe.survey.core.domain.repository.media.SurveyMediaDomainRepository;
import vn.sunvibe.survey.core.domain.repository.media.SurveyMediaVariantDomainRepository;

/**
 * The one safety stop of the two loops that delete {@code media/} objects without a stored variant row, the sweep and
 * the daily full listing (survey-media spec 4.4 step 4; SV-213). An empty or wrongly restored database makes every good
 * photo look like an orphan, and the store keeps no versions (ADR-011 decision 1), so such a delete is final. An object
 * therefore goes only when its photo's own row proves it a left-over: the photo ended REJECTED, FAILED or CANCELLED, or
 * it is READY with other objects as its variants. No photo leaves these states and no path deletes such a row, so the
 * answer does not change with the time that passes or with what else is stored.
 *
 * <p>Every other object over 60 minutes that no row references is held, one or a thousand: its photo is unknown, or
 * never received a file by this database. While one is held neither loop deletes any; all of them are counted as
 * orphans that could not be deleted, open the ORPHAN_OVERDUE incident and pause intake (survey-media BR-18).
 *
 * <p>A photo that was being checked at the hour of an older backup is ended by the first sweep after the restore,
 * because its source is gone, though its objects may be good. So the objects of a photo that is still PROCESSING, or
 * was REJECTED or FAILED less than {@link #ENDED_KEPT} ago, wait: they are not deleted, and stop no other delete.
 *
 * <p>Quarantine is not judged: ADR-011 decision 5 ends every upload before its source is 55 minutes old, so what is
 * older is no longer usable whatever the database says, and survey-media BR-4 wants it gone within the hour.
 */
@Component
public class MediaOrphanGuard {

    static final Duration ORPHAN_AGE = Duration.ofMinutes(60);
    static final Duration ENDED_KEPT = Duration.ofHours(12);
    /** The sweep's window. */
    static final Duration RECENT = Duration.ofHours(48);
    private static final Duration PAUSE_MARGIN = Duration.ofHours(1);
    static final int PAGE = 1000;

    private static final Logger log = LoggerFactory.getLogger(MediaOrphanGuard.class);

    private final MediaObjectStore store;
    private final SurveyMediaDomainRepository media;
    private final SurveyMediaVariantDomainRepository variants;
    private final boolean force;

    public MediaOrphanGuard(MediaObjectStore store, SurveyMediaDomainRepository media,
                            SurveyMediaVariantDomainRepository variants,
                            @Value("${app.survey.media.delete-orphans-force:false}") boolean force) {
        this.store = store;
        this.media = media;
        this.variants = variants;
        this.force = force;
        if (force) {
            log.warn("app.survey.media.delete-orphans-force is on: the survey media orphan safety stop is off");
        }
    }

    /**
     * The unreferenced objects over 60 minutes of one listed page: those that must stay, those that may go, those that
     * a later pass decides, and how many of the second only the operator's override lets go.
     */
    record Judged(List<ListedObject> held, List<ListedObject> leftOvers, List<ListedObject> waiting, int released) {

        List<ListedObject> orphans() {
            List<ListedObject> all = new ArrayList<>(held);
            all.addAll(leftOvers);
            return all;
        }
    }

    Judged judge(ObjectPage page, Instant now) {
        List<ListedObject> old = page.objects().stream().filter(object -> object.lastModified() != null
                && !object.lastModified().isAfter(now.minus(ORPHAN_AGE))).toList();
        Set<String> stored = variants.findStoredKeys(old.stream().map(ListedObject::key).toList());
        List<ListedObject> unreferenced = old.stream().filter(object -> !stored.contains(object.key())).toList();
        List<ListedObject> held = new ArrayList<>();
        List<ListedObject> leftOvers = new ArrayList<>();
        List<ListedObject> waiting = new ArrayList<>();
        int released = 0;
        Map<String, SurveyMedia> photos = photosOf(unreferenced);
        for (ListedObject object : unreferenced) {
            switch (evidence(object.key(), photos.get(photoIdOf(object.key())), now)) {
                case HELD -> {
                    // in the order of the keys, as listed
                    (force ? leftOvers : held).add(object);
                    released += force ? 1 : 0;
                }
                case LEFT_OVER -> leftOvers.add(object);
                case WAITS -> waiting.add(object);
                case REFERENCED -> {
                    // no orphan any more
                }
            }
        }
        return new Judged(held, leftOvers, waiting, released);
    }

    private Map<String, SurveyMedia> photosOf(List<ListedObject> objects) {
        List<SurveyMediaId> ids = objects.stream().map(object -> photoIdOf(object.key())).distinct()
                .filter(SurveyMediaId::isValid).map(SurveyMediaId::of).toList();
        return ids.isEmpty() ? Map.of() : media.findByIds(ids).stream()
                .collect(Collectors.toMap(photo -> photo.getId().getValue(), Function.identity()));
    }

    private static Evidence evidence(String key, SurveyMedia photoOrNull, Instant now) {
        if (photoOrNull == null) {
            return Evidence.HELD;
        }
        return switch (photoOrNull.getStatus()) {
            case PROCESSING -> Evidence.WAITS;
            // removed before it was ready, in every later state of the database too
            case CANCELLED -> Evidence.LEFT_OVER;
            case REJECTED, FAILED -> photoOrNull.getFinishedAt().isAfter(now.minus(ENDED_KEPT))
                    ? Evidence.WAITS : Evidence.LEFT_OVER;
            // the photo may have become ready since the rows were read: then the object is one of its variants
            case READY -> photoOrNull.getVariants().stream().anyMatch(variant -> variant.storageKey().equals(key))
                    ? Evidence.REFERENCED : photoOrNull.getVariants().isEmpty() ? Evidence.HELD : Evidence.LEFT_OVER;
            case AWAITING_CONTENT, RECEIVING, UPLOAD_EXPIRED -> Evidence.HELD;
        };
    }

    /**
     * Lists {@code media/} after the key to its end, deleting nothing, until the visitor answers false; true when every
     * page was visited. A listing that fails is the caller's to handle.
     */
    boolean eachPage(String afterOrNull, Instant now, Predicate<Judged> visitor) {
        String after = afterOrNull;
        while (true) {
            ObjectPage page = store.list(Bucket.MEDIA, "media/", after, PAGE);
            if (!visitor.test(judge(page, now))) {
                return false;
            }
            if (!page.truncated() || page.objects().isEmpty()) {
                return true;
            }
            after = page.objects().get(page.objects().size() - 1).key();
        }
    }

    /**
     * The key the sweep lists after: media ids are time-ordered server ULIDs. During a pause it looks back from the time
     * the pause began, and an hour more, because the pause is written at the end of the sweep that found its reason: what
     * was held then stays in view for as long as the pause lasts.
     */
    static String recentStart(Instant now, Instant pausedSinceOrNull) {
        Instant from = pausedSinceOrNull == null || pausedSinceOrNull.isAfter(now) ? now
                : pausedSinceOrNull.minus(PAUSE_MARGIN);
        return "media/" + MediaSweeper.ulidTime(from.minus(RECENT));
    }

    /** The photo id of a {@code media/} key, or {@code ?} when the segment is no ULID (never a name in a log). */
    static String photoIdOf(String key) {
        String[] parts = key.split("/");
        return parts.length > 1 && SurveyMediaId.isValid(parts[1]) ? parts[1] : "?";
    }

    /** Whether nothing may be deleted because so many objects are held; logs the counts only. */
    boolean stops(long held, long released) {
        if (released > 0) {
            log.warn("Survey media orphan safety stop is off (app.survey.media.delete-orphans-force): {} object(s) under"
                    + " media/ belong to no photo that this database knows as finished and may be deleted", released);
        }
        if (held == 0) {
            return false;
        }
        log.error("Survey media orphan deletion stopped: {} object(s) under media/ belong to no photo that this database"
                + " knows as finished (an empty or wrongly restored database?); none deleted", held);
        return true;
    }

    /** What the photo's row says of an object that no variant row references. */
    private enum Evidence { HELD, LEFT_OVER, WAITS, REFERENCED }
}
