package vn.sunvibe.listing.core.infrastructure.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyRemovalJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPublicPhotoSweepJob;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The scheduler of the public photo copies (listing-publish E06-S14 spec 5.1): four threads
 * ({@code listing-public-photo-}), one for each of its tasks, so none waits for another. It is no bean of a scheduler type:
 * such a bean would switch off Boot's default scheduler, which runs the modules' {@code @Scheduled} jobs. The tasks are
 * registered whenever a public store is configured, whatever the switch of the publication says: removals, the sweep and
 * their alerts go on while it is off (ADR-013 amendment, point 7). At shutdown no further attempt is begun, and a step that
 * runs gets {@value #SHUTDOWN_SECONDS} seconds to end; an attempt that is cut off is taken up when its lease has ended.
 */
public class ListingPublicPhotoScheduling implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ListingPublicPhotoScheduling.class);

    private static final int THREADS = 4;
    private static final int SHUTDOWN_SECONDS = 10;

    /** A scheduled task: its first turn comes after the start delay, each further one after the delay from the last's end. */
    public record Task(String name, Duration startDelay, Duration delay) {
    }

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final List<Task> registered = new ArrayList<>();
    private final ListingPhotoCopyJob copy;

    public ListingPublicPhotoScheduling(PhotoPublicationSettings settings, Duration poll, Duration sweepStartDelay,
                                        Duration sweepInterval, ListingPhotoCopyJob copy,
                                        ListingPhotoCopyRemovalJob removal, ListingPublicPhotoSweepJob sweep) {
        this.copy = copy;
        scheduler.setPoolSize(THREADS);
        scheduler.setThreadNamePrefix("listing-public-photo-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(SHUTDOWN_SECONDS);
        // the jobs handle what they expect; the text of anything else may hold a key
        scheduler.setErrorHandler(escaped -> log.error("A task of the public photo copies broke off ({}); it runs again",
                escaped.getClass().getSimpleName()));
        scheduler.initialize();
        if (settings.storeConfigured()) {
            schedule(new Task("listing-public-photo-copy-1", poll, poll), copy::run);
            schedule(new Task("listing-public-photo-copy-2", poll, poll), copy::run);
            schedule(new Task("listing-public-photo-removal", poll, poll), removal::run);
            schedule(new Task("listing-public-photo-sweep", sweepStartDelay, sweepInterval), sweep::run);
        }
    }

    /** The scheduled tasks. */
    public List<Task> registeredTasks() {
        return List.copyOf(registered);
    }

    @Override
    public void destroy() {
        // before the wait: a turn over a long queue would else begin attempt after attempt while the wait runs out
        copy.stop();
        scheduler.shutdown();
        // whatever the wait did not see end
        scheduler.getScheduledExecutor().shutdownNow();
    }

    private void schedule(Task task, Runnable work) {
        scheduler.scheduleWithFixedDelay(work, scheduler.getClock().instant().plus(task.startDelay()), task.delay());
        registered.add(task);
    }
}
