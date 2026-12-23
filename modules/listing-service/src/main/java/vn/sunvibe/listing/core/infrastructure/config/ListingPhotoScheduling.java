package vn.sunvibe.listing.core.infrastructure.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoProcessingJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoSweepJob;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The listing photos' own scheduler (listing-publish E06-S12 spec 5.9): two threads ({@code listing-photo-}), so a long
 * sweep keeps no photo waiting. It is no bean of a scheduler type: such a bean would switch off Boot's default scheduler,
 * which runs the modules' {@code @Scheduled} jobs. The run is registered only while processing is on, the sweep whenever
 * there is a store. At shutdown no further photo is begun, and a step that runs gets {@value #SHUTDOWN_SECONDS} seconds to
 * end; a photo whose run is cut off comes back with its lease.
 */
public class ListingPhotoScheduling implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoScheduling.class);

    private static final int SHUTDOWN_SECONDS = 10;

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final Set<String> registered = new LinkedHashSet<>();
    private final ListingPhotoProcessingJob run;

    public ListingPhotoScheduling(ListingPhotoSettings uploads, ListingPhotoProcessingSettings settings,
                                  ListingPhotoProcessingJob run, ListingPhotoSweepJob sweep) {
        this.run = run;
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("listing-photo-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(SHUTDOWN_SECONDS);
        // both jobs handle what they expect; the text of anything else may hold a key
        scheduler.setErrorHandler(escaped -> log.error("A task of the listing photos broke off ({}); it runs again",
                escaped.getClass().getSimpleName()));
        scheduler.initialize();
        if (settings.processingEnabled()) {
            schedule("listing-photo-run", run::run, settings.workerPoll(), settings.workerPoll());
        }
        if (uploads.store() != StoreKind.NONE) {
            schedule("listing-photo-sweep", sweep::run, settings.sweepStartDelay(), settings.sweepInterval());
        }
    }

    /** The names of the scheduled tasks. */
    public Set<String> registeredTasks() {
        return Set.copyOf(registered);
    }

    @Override
    public void destroy() {
        // before the wait: a turn over a long queue would else begin photo after photo while the wait runs out
        run.stop();
        scheduler.shutdown();
        // whatever the wait did not see end
        scheduler.getScheduledExecutor().shutdownNow();
    }

    private void schedule(String name, Runnable task, Duration startDelay, Duration delay) {
        scheduler.scheduleWithFixedDelay(task, scheduler.getClock().instant().plus(startDelay), delay);
        registered.add(name);
    }
}
