package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.assertj.core.groups.Tuple;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.listing.core.application.service.DisplayConditionsAssembler;
import vn.sunvibe.listing.core.application.service.ListingPhotoCopyService;
import vn.sunvibe.listing.core.application.service.PhotoCopySteps;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoVariantReadPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicPhotoSweepUseCase;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.infrastructure.config.ListingPhotoConfig;
import vn.sunvibe.listing.core.infrastructure.config.ListingPublicPhotoConfig;
import vn.sunvibe.listing.core.infrastructure.config.ListingPublicPhotoScheduling;
import vn.sunvibe.listing.core.infrastructure.config.ListingPublicPhotoScheduling.Task;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyRemovalJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPublicPhotoSweepJob;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

/**
 * The loops of the public photo copies (listing-publish E06-S14 spec 5.1, 5.10): four tasks when a public store is
 * configured, whatever the switch of the publication says, and none without one; none of them waits for another
 * (S14-AC-17); Boot's default scheduler stays the only bean of its type; the shutdown.
 */
class ListingPublicPhotoSchedulingConfigTest {

	private static final long BOUND_SECONDS = 10;
	private static final Duration TICK = Duration.ofMillis(10);
	private static final String PUBLIC = "app.listing.public-media.";
	private static final String PRIVATE = "app.listing.media.";

	@TempDir
	private Path root;

	private final AtomicInteger dueWorkTurns = new AtomicInteger();
	private final ListingPhotoCopyDomainRepository copies = nothingDue();

	/** No task of these contexts comes to its turn. */
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
			.withUserConfiguration(ListingPhotoConfig.class, ListingPublicPhotoConfig.class, ModuleJobs.class)
			.withBean(ListingPhotoCopyDomainRepository.class, () -> copies)
			.withBean(ListingPhotoCopyJob.class, () -> new ListingPhotoCopyJob(new Copies(() -> false, () -> { })))
			.withBean(ListingPhotoCopyRemovalJob.class,
					() -> new ListingPhotoCopyRemovalJob(new Copies(() -> false, () -> { })))
			.withBean(ListingPublicPhotoSweepJob.class, () -> new ListingPublicPhotoSweepJob(() -> { }))
			.withInitializer(context -> {
				context.getEnvironment().setActiveProfiles("test");
				// as Spring Boot reads a time such as 5s
				context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
			});

	@Test
	void noStore_noLoopRegistered() {
		runner.run(context -> assertThat(context.getBean(ListingPublicPhotoScheduling.class).registeredTasks()).isEmpty());
	}

	/** S14-AC-17: removals and the sweep run with the publication off too; the attempts then find it off at each turn. */
	@Test
	void store_fourTasksWithTheirDelays() {
		Duration poll = Duration.ofSeconds(5);
		for (String publication : List.of("false", "true")) {
			withStore().withPropertyValues(PUBLIC + "publication-enabled=" + publication).run(context -> {
				assertThat(context.getBean(PhotoPublicationSettings.class).publicationEnabled())
						.isEqualTo(Boolean.valueOf(publication));
				assertThat(context.getBean(ListingPublicPhotoScheduling.class).registeredTasks()).containsExactlyInAnyOrder(
						new Task("listing-public-photo-copy-1", poll, poll),
						new Task("listing-public-photo-copy-2", poll, poll),
						new Task("listing-public-photo-removal", poll, poll),
						new Task("listing-public-photo-sweep", Duration.ofMinutes(2), Duration.ofHours(1)));
				assertThat(context.getBeansOfType(TaskScheduler.class).values()).singleElement()
						.isInstanceOfSatisfying(ThreadPoolTaskScheduler.class,
								scheduler -> assertThat(scheduler.getThreadNamePrefix()).isEqualTo("scheduling-"));
			});
		}
	}

	@Test
	void configuredTimes_reachTheTasks() {
		withStore().withPropertyValues(PUBLIC + "worker.poll=24h", PUBLIC + "sweep.start-delay=23h",
				PUBLIC + "sweep.interval=22h").run(context -> assertThat(
						context.getBean(ListingPublicPhotoScheduling.class).registeredTasks())
						.extracting(Task::startDelay, Task::delay)
						.containsExactlyInAnyOrder(hours(24, 24), hours(24, 24), hours(24, 24), hours(23, 22)));
	}

	/** The scheduler gets its turn between the copies of a long queue. */
	@Test
	void copyJob_alwaysWork_stopsAfterFifty() {
		AtomicInteger calls = new AtomicInteger();

		new ListingPhotoCopyJob(new Copies(() -> calls.incrementAndGet() > 0, () -> { })).run();
		assertThat(calls).hasValue(50);

		calls.set(0);
		new ListingPhotoCopyJob(new Copies(() -> calls.incrementAndGet() < 3, () -> { })).run();
		assertThat(calls).as("until there is no work").hasValue(3);
	}

	/** S14-AC-17: a sweep that never comes back cannot say so itself; the due work goes on beside it and does. */
	@Test
	void sweepHeld_dueWorkGoesOn_overdueWritten() throws Exception {
		ListAppender<ILoggingEvent> log = listenTo(ListingPhotoCopyService.class);
		CountDownLatch sweeping = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ListingPhotoCopyService service = serviceTwoHoursAhead();
		ListingPublicPhotoScheduling scheduling = scheduling(service, () -> {
			sweeping.countDown();
			await(release);
		});
		try {
			assertThat(sweeping.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
			int before = dueWorkTurns.get();
			awaitTurns(before + 2);
		} finally {
			release.countDown();
			scheduling.destroy();
			stopListening(ListingPhotoCopyService.class, log);
		}
		assertThat(log.list).as("once, and again only after an hour").singleElement().satisfies(line -> {
			assertThat(line.getLevel()).isEqualTo(Level.ERROR);
			assertThat(line.getFormattedMessage()).isEqualTo("LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE");
			assertThat(line.getThreadName()).startsWith("listing-public-photo-");
		});
	}

	/** Four threads: both attempts may wait for a store while removals and the sweep come to their turn. */
	@Test
	void twoCopiesHeld_dueWorkGoesOn() throws Exception {
		CountDownLatch copying = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		CountDownLatch dueWork = new CountDownLatch(3);
		AtomicInteger sweeps = new AtomicInteger();
		ListingPublicPhotoScheduling scheduling = scheduling(new Copies(() -> {
			copying.countDown();
			await(release);
			return false;
		}, () -> {
			if (copying.getCount() == 0 && sweeps.get() > 0) {
				dueWork.countDown();
			}
		}), sweeps::incrementAndGet, TICK, Duration.ofHours(1));
		try {
			assertThat(copying.await(BOUND_SECONDS, TimeUnit.SECONDS)).as("two attempts at once").isTrue();
			assertThat(dueWork.await(BOUND_SECONDS, TimeUnit.SECONDS)).as("the due work goes on").isTrue();
		} finally {
			release.countDown();
			scheduling.destroy();
		}
		assertThat(sweeps).as("after its start delay, and again only after its interval").hasValue(1);
	}

	/** The message of an exception may hold a key: only its class is logged, and the next turn comes. */
	@Test
	void taskFails_nextRunComes() throws Exception {
		ListAppender<ILoggingEvent> log = listenTo(ListingPublicPhotoScheduling.class);
		CountDownLatch copyTurns = new CountDownLatch(3);
		CountDownLatch removalTurns = new CountDownLatch(2);
		CountDownLatch sweepTurns = new CountDownLatch(2);
		ListingPublicPhotoScheduling scheduling = scheduling(new Copies(() -> {
			copyTurns.countDown();
			throw new IllegalStateException("a text with data");
		}, () -> {
			removalTurns.countDown();
			throw new IllegalStateException("a text with data");
		}), () -> {
			sweepTurns.countDown();
			throw new IllegalStateException("a text with data");
		}, TICK, TICK);
		try {
			for (CountDownLatch turns : List.of(copyTurns, removalTurns, sweepTurns)) {
				assertThat(turns.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
			}
		} finally {
			scheduling.destroy();
			stopListening(ListingPublicPhotoScheduling.class, log);
		}
		assertThat(log.list).isNotEmpty().allSatisfy(line -> {
			assertThat(line.getLevel()).isEqualTo(Level.ERROR);
			assertThat(line.getFormattedMessage()).contains("IllegalStateException").doesNotContain("data");
			assertThat(line.getThrowableProxy()).isNull();
		});
	}

	/** A stopping instance lets the copy in hand end, begins no other one of a long queue and leaves no thread behind. */
	@Test
	void close_runningLoopEnds() throws Exception {
		Queue<Thread> threads = new ConcurrentLinkedQueue<>();
		CountDownLatch inHand = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger begun = new AtomicInteger();
		AtomicInteger ended = new AtomicInteger();
		ListingPublicPhotoScheduling scheduling = scheduling(new Copies(() -> {
			threads.add(Thread.currentThread());
			begun.incrementAndGet();
			inHand.countDown();
			if (await(release)) {
				ended.incrementAndGet();
			}
			return true;
		}, () -> threads.add(Thread.currentThread())), () -> threads.add(Thread.currentThread()), TICK, TICK);
		assertThat(inHand.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();

		Thread stopping = Thread.ofPlatform().start(scheduling::destroy);
		long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND_SECONDS);
		while (stopping.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < giveUp) {
			Thread.onSpinWait();
		}
		assertThat(stopping.getState()).as("destroy waits for the copies").isEqualTo(Thread.State.TIMED_WAITING);
		release.countDown();

		assertThat(stopping.join(Duration.ofSeconds(2 * BOUND_SECONDS))).as("destroy returns").isTrue();
		assertThat(ended).as("the copies in hand").hasValue(2);
		assertThat(begun).hasValue(2);
		for (Thread thread : threads) {
			thread.join(Duration.ofSeconds(BOUND_SECONDS));
			assertThat(thread.isAlive()).as(thread.getName()).isFalse();
		}
	}

	private ApplicationContextRunner withStore() {
		return runner.withPropertyValues(PRIVATE + "store=local", PRIVATE + "local.root=" + root.resolve("private"),
				PUBLIC + "store=local", PUBLIC + "local.root=" + root.resolve("public"),
				PUBLIC + "base-url=http://127.0.0.1:" + freePort());
	}

	/** All four tasks at once, the first three again and again. */
	private static ListingPublicPhotoScheduling scheduling(ListingPhotoCopyUseCase copies,
			ListingPublicPhotoSweepUseCase sweep) {
		return scheduling(copies, sweep, TICK, TICK);
	}

	private static ListingPublicPhotoScheduling scheduling(ListingPhotoCopyUseCase copies,
			ListingPublicPhotoSweepUseCase sweep, Duration sweepStartDelay, Duration sweepInterval) {
		return new ListingPublicPhotoScheduling(new PhotoPublicationSettings(false, true), TICK, sweepStartDelay,
				sweepInterval, new ListingPhotoCopyJob(copies), new ListingPhotoCopyRemovalJob(copies),
				new ListingPublicPhotoSweepJob(sweep));
	}

	/**
	 * The real worker with the publication off, so its loops claim nothing, over a database on which nothing lapsed and no
	 * pass is due; so nothing reaches a double that refuses. Its clock says that the instance started two hours ago.
	 */
	private ListingPhotoCopyService serviceTwoHoursAhead() {
		PlatformTransactionManager transactions = new NoTransactions();
		PhotoPublicationSettings settings = new PhotoPublicationSettings(false, true);
		AdvertisingRightPort rights = refusing(AdvertisingRightPort.class);
		ListingDomainRepository listings = refusing(ListingDomainRepository.class);
		PhotoCopySteps steps = new PhotoCopySteps(listings, refusing(ListingPhotoDomainRepository.class), copies,
				new DisplayConditionsAssembler(rights, refusing(UnitInventoryPort.class), listings), rights, settings,
				refusing(EventOutboxPort.class));
		return new ListingPhotoCopyService(copies, steps, settings, refusing(PhotoVariantReadPort.class),
				refusing(PublicPhotoPutPort.class), refusing(PublicPhotoDeletePort.class), refusing(ImageHostPort.class),
				new PublicPhotoSweepTimes(AppClock.currentUTC()), () -> "01CPYSCHEDT0KEN00000000001",
				new TransactionTemplate(transactions), new CommandTransaction(refusing(LockWaitPort.class), transactions),
				() -> AppClock.currentUTC().plus(Duration.ofHours(2)));
	}

	/** Copies of which none is on record, lapsed or due; it counts the turns of the due work. */
	private ListingPhotoCopyDomainRepository nothingDue() {
		return proxy(ListingPhotoCopyDomainRepository.class, name -> switch (name) {
			case "anyNotGone" -> false;
			case "findLapsed" -> {
				dueWorkTurns.incrementAndGet();
				yield List.of();
			}
			case "findDuePasses" -> List.of();
			default -> throw new UnsupportedOperationException(name + " is not called by this test");
		});
	}

	private static <T> T refusing(Class<T> type) {
		return proxy(type, name -> {
			throw new UnsupportedOperationException(type.getSimpleName() + "." + name + " is not called by this test");
		});
	}

	private static <T> T proxy(Class<T> type, Answers answers) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
				(proxy, method, arguments) -> {
					if (method.getDeclaringClass() == Object.class) {
						return switch (method.getName()) {
							case "equals" -> proxy == arguments[0];
							case "hashCode" -> System.identityHashCode(proxy);
							default -> type.getSimpleName() + " stub";
						};
					}
					return answers.to(method.getName());
				}));
	}

	private void awaitTurns(int turns) {
		long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(BOUND_SECONDS);
		while (dueWorkTurns.get() < turns && System.nanoTime() < giveUp) {
			Thread.onSpinWait();
		}
		assertThat(dueWorkTurns.get()).as("turns of the due work").isGreaterThanOrEqualTo(turns);
	}

	/** Waits for the latch or the time; false when the thread was told to stop. */
	private static boolean await(CountDownLatch latch) {
		try {
			latch.await(3 * BOUND_SECONDS, TimeUnit.SECONDS);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static Tuple hours(int startDelay, int delay) {
		return tuple(Duration.ofHours(startDelay), Duration.ofHours(delay));
	}

	private static ListAppender<ILoggingEvent> listenTo(Class<?> type) {
		ListAppender<ILoggingEvent> log = new ListAppender<>();
		log.start();
		((Logger) LoggerFactory.getLogger(type)).addAppender(log);
		return log;
	}

	private static void stopListening(Class<?> type, ListAppender<ILoggingEvent> log) {
		((Logger) LoggerFactory.getLogger(type)).detachAppender(log);
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return socket.getLocalPort();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** What a double answers to the method of that name. */
	private interface Answers {

		Object to(String method);
	}

	private record Copies(BooleanSupplier next, Runnable dueWork) implements ListingPhotoCopyUseCase {

		@Override
		public boolean copyNext() {
			return next.getAsBoolean();
		}

		@Override
		public void runDueWork() {
			dueWork.run();
		}
	}

	private static final class NoTransactions implements PlatformTransactionManager {

		@Override
		public TransactionStatus getTransaction(TransactionDefinition definition) {
			return new SimpleTransactionStatus();
		}

		@Override
		public void commit(TransactionStatus status) {
		}

		@Override
		public void rollback(TransactionStatus status) {
		}
	}

	/** Stands for the modules' {@code @Scheduled} jobs, for which Boot makes its default scheduler. */
	@Configuration(proxyBeanMethods = false)
	@EnableScheduling
	static class ModuleJobs {
	}
}
