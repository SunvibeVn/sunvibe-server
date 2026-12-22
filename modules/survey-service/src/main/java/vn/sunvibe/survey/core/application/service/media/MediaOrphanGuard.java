package vn.sunvibe.survey.core.application.service.media;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.ListedObject;
import vn.sunvibe.media.store.MediaObjectStore.ObjectPage;
import vn.sunvibe.survey.core.domain.repository.media.SurveyMediaVariantDomainRepository;

/**
 * The one safety stop of the two loops that delete {@code media/} objects without a stored variant row, the sweep and
 * the daily full listing (survey-media spec 4.4 step 4; SV-213). An empty or wrongly restored database makes every good
 * photo look like an orphan, and the store keeps no versions (ADR-011 decision 1), so such a delete is final. Both
 * loops therefore judge first and delete after: when the orphans are too many, neither deletes any; they stay counted
 * as orphans that could not be deleted, open the ORPHAN_OVERDUE incident and pause intake (survey-media BR-18).
 *
 * <p>The threshold follows the restore reconciliation's: more than half of a sample of {@link #MIN_SAMPLE}. In a sound
 * database an orphan is a rare left-over (a crash between a put and its row, or a failed delete), never most of what is
 * stored. The sample is counted in objects, of which a photo has three, where the reconciliation counts photos: the
 * stop works from about seven photos on. So the left-overs of a job that keeps failing can trip it on a quiet site; an
 * operator lets those go (scripts/ops/README.md 6.1), while a photo deleted by mistake never comes back. Below the
 * sample there is no evidence, and ADR-011 decision 5 still wants the orphans gone. The share is taken over all pages
 * together and over each page: keys are time-ordered, so a database restored to an earlier day shows as pages without
 * rows long before it shows in the whole bucket. Half or less is not recognised as a wrong database.
 *
 * <p>Quarantine is not judged: ADR-011 decision 5 ends every upload before its source is 55 minutes old, so what is
 * older is no longer usable whatever the database says, and survey-media BR-4 wants it gone within the hour.
 */
@Component
public class MediaOrphanGuard {

    static final int MIN_SAMPLE = MediaRestoreReconciliation.MIN_SAMPLE;
    static final Duration ORPHAN_AGE = Duration.ofMinutes(60);
    /** The sweep's window. */
    static final Duration RECENT = Duration.ofHours(48);
    /** Doublings of a window too small to judge: back over more than ten years. */
    private static final int WIDENINGS = 11;
    static final int PAGE = 1000;
    private static final Pattern MEDIA_ID = Pattern.compile("[0-9A-HJKMNP-TV-Z]{26}");

    private static final Logger log = LoggerFactory.getLogger(MediaOrphanGuard.class);

    private final MediaObjectStore store;
    private final SurveyMediaVariantDomainRepository variants;
    private final boolean force;

    public MediaOrphanGuard(MediaObjectStore store, SurveyMediaVariantDomainRepository variants,
                            @Value("${app.survey.media.delete-orphans-force:false}") boolean force) {
        this.store = store;
        this.variants = variants;
        this.force = force;
        if (force) {
            log.warn("app.survey.media.delete-orphans-force is on: the survey media orphan safety stop is off");
        }
    }

    /** One listed page: how many objects are over 60 minutes, and those among them no stored variant row references. */
    record Judged(int objects, List<ListedObject> orphans) {
    }

    Judged judge(ObjectPage page, Instant now) {
        List<ListedObject> old = page.objects().stream().filter(object -> object.lastModified() != null
                && !object.lastModified().isAfter(now.minus(ORPHAN_AGE))).toList();
        Set<String> stored = variants.findStoredKeys(old.stream().map(ListedObject::key).toList());
        return new Judged(old.size(), old.stream().filter(object -> !stored.contains(object.key())).toList());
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
     * Whether the orphans of the last 48 hours must stay, by the sweep's window. A window too small to judge (two quiet
     * days) is widened back in time until it holds the sample, so the most recent photos decide: they are the ones a
     * database restored to an earlier day has lost.
     */
    boolean stopsRecent(Share window, Instant now) {
        Share recent = window;
        Duration back = RECENT;
        for (int i = 0; recent.objects < MIN_SAMPLE && i < WIDENINGS; i++) {
            back = back.multipliedBy(2);
            recent = share();
            eachPage(keyBefore(now.minus(back)), now, collect(recent));
        }
        return stops(recent);
    }

    /** The share of the last 48 hours, as the sweep reads it. */
    Share recent(Instant now) {
        Share window = share();
        eachPage(recentStart(now), now, collect(window));
        return window;
    }

    private static Predicate<Judged> collect(Share share) {
        return page -> {
            share.add(page);
            return true;
        };
    }

    /** The key the sweep lists after: media ids are time-ordered server ULIDs. */
    static String recentStart(Instant now) {
        return keyBefore(now.minus(RECENT));
    }

    private static String keyBefore(Instant time) {
        return "media/" + MediaSweeper.ulidTime(time);
    }

    /** The photo id of a {@code media/} key, or {@code ?} when the segment is no ULID (never a name in a log). */
    static String photoIdOf(String key) {
        String[] parts = key.split("/");
        return parts.length > 1 && MEDIA_ID.matcher(parts[1]).matches() ? parts[1] : "?";
    }

    /** Whether the orphans of this one page must stay. */
    boolean stops(Judged page) {
        Share share = share();
        share.add(page);
        return stops(share);
    }

    /** Whether nothing may be deleted, by this share; logs counts only. */
    boolean stops(Share share) {
        if (!share.abnormal()) {
            return false;
        }
        if (force) {
            log.warn("Survey media orphan safety stop is switched off by app.survey.media.delete-orphans-force: {} of {}"
                    + " object(s) under media/ have no stored row and may be deleted", share.orphans, share.objects);
            return false;
        }
        log.error("Survey media orphan deletion stopped: {} of {} object(s) under media/ have no stored row (an empty or"
                + " wrongly restored database?); none deleted", share.orphans, share.objects);
        return true;
    }

    private static boolean tooMany(long orphans, long objects) {
        return objects >= MIN_SAMPLE && orphans * 2 > objects;
    }

    Share share() {
        return new Share();
    }

    /** The objects and orphans of the pages added so far. */
    static final class Share {

        private long objects;
        private long orphans;
        private boolean abnormalPage;

        void add(Judged page) {
            objects += page.objects();
            orphans += page.orphans().size();
            abnormalPage |= tooMany(page.orphans().size(), page.objects());
        }

        private boolean abnormal() {
            return abnormalPage || tooMany(orphans, objects);
        }
    }
}
