package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings.StoreKind;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoProcessingUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoSweepUseCase;
import vn.sunvibe.listing.core.infrastructure.config.ListingPhotoConfig;
import vn.sunvibe.listing.core.infrastructure.config.ListingPhotoProcessingConfig;
import vn.sunvibe.listing.core.infrastructure.config.ListingPhotoScheduling;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoProcessingJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoSweepJob;

/**
 * The listing photos' own scheduler (listing-publish E06-S12 spec 5.9): which of its two tasks run under which switch,
 * that Boot's default scheduler stays the only bean of its type, the bound of one turn of the run, and the shutdown.
 */
class ListingPhotoSchedulingConfigTest {

	private static final long BOUND_SECONDS = 10;
	private static final String LISTING = "app.listing.media.";
	private static final String RUN = "listing-photo-run";
	private static final String SWEEP = "listing-photo-sweep";

	@TempDir
	private Path root;

	/** No task of these contexts comes to its turn. */
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
			.withUserConfiguration(ListingPhotoConfig.class, ListingPhotoProcessingConfig.class, ModuleJobs.class)
			.withBean(ListingPhotoProcessingJob.class, () -> new ListingPhotoProcessingJob(() -> false))
			.withBean(ListingPhotoSweepJob.class, () -> new ListingPhotoSweepJob(() -> { }))
			.withInitializer(context -> {
				context.getEnvironment().setActiveProfiles("test");
				// as Spring Boot reads a time such as 24h
				context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
			})
			.withPropertyValues(LISTING + "worker.poll=24h", LISTING + "sweep.start-delay=24h");

	@Test
	void registered_eachSwitch_itsTasks() {
		runner.run(context -> assertThat(context.getBean(ListingPhotoScheduling.class).registeredTasks()).isEmpty());
		withStore().run(context -> assertThat(context.getBean(ListingPhotoScheduling.class).registeredTasks())
				.containsExactly(SWEEP));
		withProcessing().run(context -> assertThat(context.getBean(ListingPhotoScheduling.class).registeredTasks())
				.containsExactlyInAnyOrder(RUN, SWEEP));
	}

	/** A scheduler bean of listing's would make Boot's back off and leave the count at one: the prefix tells them apart. */
	@Test
	void context_scheduler_defaultStaysTheOnlyBean() {
		withProcessing().run(context -> {
			assertThat(context.getBean(ListingPhotoScheduling.class).registeredTasks()).isNotEmpty();
			assertThat(context.getBeansOfType(TaskScheduler.class).values()).singleElement()
					.isInstanceOfSatisfying(ThreadPoolTaskScheduler.class,
							scheduler -> assertThat(scheduler.getThreadNamePrefix()).isEqualTo("scheduling-"));
		});
	}

	/** The scheduler gets its turn between the photos of a long queue. */
	@Test
	void runJob_alwaysWork_stopsAfterFifty() {
		AtomicInteger calls = new AtomicInteger();

		new ListingPhotoProcessingJob(() -> {
			calls.incrementAndGet();
			return true;
		}).run();

		assertThat(calls).hasValue(50);
	}

	@Test
	void runJob_noWork_oneCall() {
		AtomicInteger calls = new AtomicInteger();

		new ListingPhotoProcessingJob(() -> {
			calls.incrementAndGet();
			return false;
		}).run();

		assertThat(calls).hasValue(1);
	}

	/** Two threads: a long sweep keeps no photo waiting. */
	@Test
	void scheduler_sweepStillRunning_runGoesOn() throws Exception {
		CountDownLatch sweeping = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CountDownLatch threeTurns = new CountDownLatch(3);
		AtomicReference<String> runThread = new AtomicReference<>();
		ListingPhotoScheduling scheduling = scheduling(() -> {
			if (sweeping.getCount() == 0) {
				runThread.set(Thread.currentThread().getName());
				threeTurns.countDown();
			}
			return false;
		}, () -> {
			sweeping.countDown();
			await(release, Duration.ofSeconds(3 * BOUND_SECONDS));
		});
		try {
			assertThat(threeTurns.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
			assertThat(runThread.get()).startsWith("listing-photo-");
		} finally {
			release.countDown();
			scheduling.destroy();
		}
	}

	/** The message of an exception may hold a key: only its class is logged, and the next turn comes. */
	@Test
	void scheduler_escapedException_classNameLoggedRunsAgain() throws Exception {
		Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoScheduling.class);
		ListAppender<ILoggingEvent> log = new ListAppender<>();
		log.start();
		logger.addAppender(log);
		CountDownLatch twoTurns = new CountDownLatch(2);
		ListingPhotoScheduling scheduling = scheduling(() -> {
			twoTurns.countDown();
			throw new IllegalStateException("a text with data");
		}, () -> { });
		try {
			assertThat(twoTurns.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
		} finally {
			scheduling.destroy();
			logger.detachAppender(log);
		}
		assertThat(log.list).isNotEmpty().allSatisfy(line -> {
			assertThat(line.getLevel()).isEqualTo(Level.ERROR);
			assertThat(line.getFormattedMessage()).contains("IllegalStateException").doesNotContain("data");
			assertThat(line.getThrowableProxy()).isNull();
		});
	}

	/** The step that runs may end, and after it no thread is left. */
	@Test
	void destroy_runningScheduler_shutDown() throws Exception {
		Queue<Thread> threads = new ConcurrentLinkedQueue<>();
		CountDownLatch sweeping = new CountDownLatch(1);
		AtomicReference<String> end = new AtomicReference<>("cut off");
		ListingPhotoScheduling scheduling = scheduling(() -> {
			threads.add(Thread.currentThread());
			return false;
		}, () -> {
			threads.add(Thread.currentThread());
			sweeping.countDown();
			if (await(new CountDownLatch(1), Duration.ofSeconds(1))) {
				end.set("ended by itself");
			}
		});
		assertThat(sweeping.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();

		scheduling.destroy();

		assertThat(end.get()).isEqualTo("ended by itself");
		for (Thread thread : threads) {
			thread.join(Duration.ofSeconds(BOUND_SECONDS));
			assertThat(thread.isAlive()).as(thread.getName()).isFalse();
		}
	}

	/**
	 * listing-publish E06-S13 spec 5.9, SV-393: a stopping instance lets the photo in hand end and begins no other one of a
	 * long queue. The photo is held until {@code destroy} waits for it, so the stop comes between the two.
	 */
	@Test
	void destroy_photoInHand_endsThenNoFurther() throws Exception {
		CountDownLatch inHand = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger begun = new AtomicInteger();
		AtomicInteger ended = new AtomicInteger();
		ListingPhotoScheduling scheduling = scheduling(() -> {
			begun.incrementAndGet();
			inHand.countDown();
			if (await(release, Duration.ofSeconds(3 * BOUND_SECONDS))) {
				ended.incrementAndGet();
			}
			return true;
		}, () -> { });
		assertThat(inHand.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();

		Thread stopping = Thread.ofPlatform().start(scheduling::destroy);
		long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND_SECONDS);
		while (stopping.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < giveUp) {
			Thread.onSpinWait();
		}
		assertThat(stopping.getState()).as("destroy waits for the photo").isEqualTo(Thread.State.TIMED_WAITING);
		release.countDown();

		assertThat(stopping.join(Duration.ofSeconds(2 * BOUND_SECONDS))).as("destroy returns").isTrue();
		assertThat(ended).as("the photo in hand").hasValue(1);
		assertThat(begun).hasValue(1);
	}

	private ApplicationContextRunner withStore() {
		return runner.withPropertyValues(LISTING + "store=local", LISTING + "local.root=" + root);
	}

	private ApplicationContextRunner withProcessing() {
		return withStore().withPropertyValues(LISTING + "processing-enabled=true", LISTING + "scanner=stub",
				LISTING + "processor.kind=isolated", LISTING + "processor.host=processor.invalid",
				LISTING + "processor.version=test-processor:1");
	}

	/** Both tasks at once and again and again, over the use cases given. */
	private ListingPhotoScheduling scheduling(ListingPhotoProcessingUseCase run, ListingPhotoSweepUseCase sweep) {
		Duration tick = Duration.ofMillis(10);
		return new ListingPhotoScheduling(
				new ListingPhotoSettings(false, true, StoreKind.LOCAL, root.toString(), null,
						new ListingPhotoSettings.S3(null, "auto", null, null, null, null), 1),
				new ListingPhotoProcessingSettings(true, ScannerKind.STUB, null, 3310, Duration.ofSeconds(30),
						ProcessorKind.ISOLATED, "processor.invalid", 7300, "test-processor:1", tick, tick, tick),
				new ListingPhotoProcessingJob(run), new ListingPhotoSweepJob(sweep));
	}

	/** Waits for the latch or the time; false when the thread was told to stop. */
	private static boolean await(CountDownLatch latch, Duration atMost) {
		try {
			latch.await(atMost.toMillis(), TimeUnit.MILLISECONDS);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** Stands for the modules' {@code @Scheduled} jobs, for which Boot makes its default scheduler. */
	@Configuration(proxyBeanMethods = false)
	@EnableScheduling
	static class ModuleJobs {
	}
}
