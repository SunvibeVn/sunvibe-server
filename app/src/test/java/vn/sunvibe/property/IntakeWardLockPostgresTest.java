package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.service.intake.IntakeCompletionService;
import vn.sunvibe.property.core.application.shared.lock.WardCreateLockPort;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeUnitMappingDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A completion takes the lock of its ward whichever way it ends, a new home or a link (property-create intake spec 5.3). A
 * latch stops one completion right before a repository call of its own transaction, and the other one is sent meanwhile.
 * Needs Docker.
 */
@Import(IntakeWardLockPostgresTest.Config.class)
class IntakeWardLockPostgresTest extends LandlordApiTestBase {

	/** The namespace of PostgresWardCreateLockAdapter. */
	private static final int WARD_LOCK_NAMESPACE = 2021;
	/** The gate of a create has read the homes of the ward and asks for the open intakes. */
	private static final String BEFORE_OPEN_INTAKES = "findOpenOfWard";
	/** The gate of a create has met an open intake and stores their case. */
	private static final String BEFORE_THE_CASE = "insertIfAbsent";
	/** A completion has passed its gate and stores the surveyed codes. */
	private static final String BEFORE_THE_CODES = "saveAll";

	/** A completion has made its checks and is about to take the lock of its ward. */
	private static final String BEFORE_THE_WARD = "tryLock";

	/** Every pair of leads is surveyed at a place of its own. */
	private static final AtomicInteger PLACES = new AtomicInteger();

	private static final AtomicReference<Stop> STOP = new AtomicReference<>();

	/** Who the owner is confirmed by: an account, or the landlord's paper. */
	private enum Path { ACCOUNT, PAPER }

	/** Stops the first command that is about to make this call, until it is released. */
	private static final class Stop {

		private final String method;
		private final CountDownLatch reached = new CountDownLatch(1);
		private final CountDownLatch go = new CountDownLatch(1);

		Stop(String method) {
			this.method = method;
			STOP.set(this);
		}

		private void before(String called) {
			if (called.equals(method) && STOP.compareAndSet(this, null)) {
				reached.countDown();
				await(go);
			}
		}

		void awaitReached() {
			await(reached);
		}

		void release() {
			STOP.compareAndSet(this, null);
			go.countDown();
		}

		private static void await(CountDownLatch latch) {
			try {
				assertTrue(latch.await(30, TimeUnit.SECONDS), "the other side never came");
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(e);
			}
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class Config {

		private static final List<Class<?>> STOPPABLE = List.of(InventoryIntakeDomainRepository.class,
				DuplicateCaseDomainRepository.class, IntakeUnitMappingDomainRepository.class, WardCreateLockPort.class);

		@Bean
		static BeanPostProcessor stoppableRepositories() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					return STOPPABLE.stream().filter(type -> type.isInstance(bean)).findFirst()
							.map(type -> stoppable(type, bean)).orElse(bean);
				}
			};
		}

		private static Object stoppable(Class<?> type, Object target) {
			return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) -> {
				Stop stop = STOP.get();
				if (stop != null) {
					stop.before(method.getName());
				}
				try {
					return method.invoke(target, arguments);
				}
				catch (InvocationTargetException e) {
					throw e.getCause();
				}
			});
		}
	}

	@Override
	String phonePrefix() {
		return "0373";
	}

	/** Whoever owns a home, on either path. */
	private record Landlord(TestUser account, String phone) {
	}

	private Landlord landlord(Path path) throws Exception {
		return path == Path.ACCOUNT ? new Landlord(owner(), null) : new Landlord(null, recordPhone());
	}

	private Passed flat(String address, Landlord landlord) throws Exception {
		return flat(address, landlord, null, null);
	}

	private Passed flat(String address, Landlord landlord, BigDecimal latitudeOrNull, BigDecimal longitudeOrNull) throws Exception {
		Passed passed = fixture.whole(leader, sale, "APARTMENT", address, latitudeOrNull, longitudeOrNull);
		if (landlord.account() == null) {
			acceptedEvidence(passed, "Nguyễn Thị Khóa Phường", landlord.phone());
		} else {
			onAccountPath(() -> checked(passed, landlord.account()));
		}
		return passed;
	}

	/** Two leads about one flat: one makes a home of it, the other links it to the home its landlord has there already. */
	private record Pair(String address, Passed create, Passed link) {
	}

	private Pair pair(Path path) throws Exception {
		String address = unique("Ward Lock Tower");
		Landlord landlord = landlord(path);
		Passed earlier = flat(address, landlord);
		readyToComplete(earlier);
		String home = completed(earlier.leadId()).path("propertyId").asString();
		// The flat was surveyed under another code then, so nothing meets when the target of the create is chosen
		jdbc.update("update inventory_unit_mappings set space_code = 'B7' where intake_id = ?", intakeId(earlier.leadId()));
		Passed create = flat(address, landlord(path));
		readyToComplete(create);
		assertEquals("OWNER_CONFIRMED", intakeRow(create.leadId()).get("status"));
		Passed link = flat(address, landlord);
		readyToLink(link, home);
		return new Pair(address, create, link);
	}

	private Callable<Result> completion(Passed passed) throws Exception {
		long version = versionOf(sale, passed.leadId());
		String hash = previewOk(passed.leadId()).path("previewHash").asString();
		return () -> complete(sale, passed.leadId(), version, hash);
	}

	private interface Meanwhile {
		void run() throws Exception;
	}

	/** The answer of this completion, which stood still before this call while the rest ran. */
	private Result stoppedAt(String method, Callable<Result> completion, Meanwhile meanwhile) throws Exception {
		Stop stop = new Stop(method);
		Future<Result> answer = executor.submit(completion);
		try {
			stop.awaitReached();
			meanwhile.run();
		}
		finally {
			// Its ward is free again before the next test, also when an assertion failed
			stop.release();
			answer.get(60, TimeUnit.SECONDS);
		}
		return answer.get();
	}

	private static JsonNode assertCompleted(Result answer) {
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	private int homesAt(Pair pair) {
		return count("select count(*) from properties where street = ?", pair.address());
	}

	/** The signal of each case of this lead's intake that is open. */
	private Map<String, Integer> openCases(Passed passed) {
		Map<String, Integer> cases = new TreeMap<>();
		jdbc.query("select signal, count(*) from inventory_duplicate_cases where intake_id = ? and status = 'OPEN' group by signal",
				row -> {
					cases.put(row.getString(1), row.getInt(2));
				}, intakeId(passed.leadId()));
		return cases;
	}

	private void assertMeetsTheLinkedHome(Pair pair) throws Exception {
		assertRefused(409, "INTAKE_DUPLICATE_CHECK", completion(pair.create()).call());
		assertEquals(1, openCases(pair.create()).get("ADDRESS"));
		assertEquals(1, homesAt(pair));
	}

	// ==================== one ward ====================

	@ParameterizedTest
	@CsvSource({BEFORE_OPEN_INTAKES + ",ACCOUNT", BEFORE_OPEN_INTAKES + ",PAPER", BEFORE_THE_CASE + ",ACCOUNT",
			BEFORE_THE_CASE + ",PAPER"})
	void link_whileACreateIsInItsGate_409_andTheCreateGetsACase(String stopAt, Path path) throws Exception {
		Pair pair = pair(path);
		Callable<Result> creating = completion(pair.create());
		Callable<Result> linking = completion(pair.link());

		Result created = stoppedAt(stopAt, creating, () -> assertRefused(409, "CONCURRENT_MODIFICATION", linking.call()));

		assertRefused(409, "INTAKE_DUPLICATE_CHECK", created);
		assertEquals(Map.of("INTAKE", 1), openCases(pair.create()));
		assertEquals(1, homesAt(pair));
		assertCompleted(linking.call());
		assertEquals(1, openCases(pair.create()).get("ADDRESS"));
		assertRefused(409, "INTAKE_STATE", creating.call());
	}

	@ParameterizedTest
	@EnumSource(Path.class)
	void create_whileALinkIsStored_409_thenACase(Path path) throws Exception {
		Pair pair = pair(path);
		Callable<Result> creating = completion(pair.create());
		Callable<Result> linking = completion(pair.link());

		Result linked = stoppedAt(BEFORE_THE_CODES, linking,
				() -> assertRefused(409, "CONCURRENT_MODIFICATION", creating.call()));

		assertCompleted(linked);
		assertEquals(Map.of(), openCases(pair.create()));
		assertMeetsTheLinkedHome(pair);
	}

	// ==================== a link from another place (property-create intake spec 4.10, SP-1, SP-5, SP-10) ====================

	/**
	 * A home of this landlord at another address, a lead 44 m from it that may complete a link onto it, and another landlord's
	 * lead at the address of that link, confirmed and without a target.
	 */
	private Pair pairFromElsewhere(Path path) throws Exception {
		// A kilometre from the homes that the tests before this one left there
		BigDecimal longitude = new BigDecimal("108.1400000").add(BigDecimal.valueOf(PLACES.getAndIncrement(), 2));
		Landlord landlord = landlord(path);
		Passed earlier = flat(unique("Ward Lock Stored"), landlord, new BigDecimal("16.2400000"), longitude);
		readyToComplete(earlier);
		String home = completed(earlier.leadId()).path("propertyId").asString();
		String address = unique("Ward Lock Elsewhere");
		Passed create = flat(address, landlord(path));
		Passed link = flat(address, landlord, new BigDecimal("16.2404000"), longitude);
		readyToLink(link, home);
		assertEquals("OWNER_CONFIRMED", intakeRow(link.leadId()).get("status"));
		return new Pair(address, create, link);
	}

	private void assertMeetsTheHomeElsewhere(Pair pair) throws Exception {
		assertRefused(409, "INTAKE_DUPLICATE_CHECK", completion(pair.create()).call());
		assertEquals(1, openCases(pair.create()).get("ADDRESS"));
		assertEquals(0, homesAt(pair));
	}

	@ParameterizedTest
	@EnumSource(Path.class)
	void create_whileALinkFromElsewhereIsStored_409_thenACase(Path path) throws Exception {
		Pair pair = pairFromElsewhere(path);
		Callable<Result> linking = completion(pair.link());
		// Its target is chosen before the other lead's evidence counts, so nothing holds it yet
		jdbc.update("update inventory_intakes set address_norm = 'elsewhere' where lead_id = ?", pair.link().leadId());
		readyToComplete(pair.create());
		jdbc.update("update inventory_intakes set address_norm = ? where lead_id = ?", AddressNormalizer.normalize(pair.address()),
				pair.link().leadId());
		Callable<Result> creating = completion(pair.create());

		Result linked = stoppedAt(BEFORE_THE_CODES, linking,
				() -> assertRefused(409, "CONCURRENT_MODIFICATION", creating.call()));

		assertCompleted(linked);
		assertEquals(Map.of(), openCases(pair.create()));
		assertMeetsTheHomeElsewhere(pair);
	}

	/** The create meets the open intake of a link that is about to commit: that case is over with the link, and the home is asked. */
	@Test
	void target_whileALinkFromElsewhereIsStored_completionAsks() throws Exception {
		Pair pair = pairFromElsewhere(Path.ACCOUNT);
		String lead = pair.create().leadId();

		Result linked = stoppedAt(BEFORE_THE_CODES, completion(pair.link()),
				() -> assertEquals("CASE_OPEN", createTarget(lead, null).body().path("status").asString()));

		assertCompleted(linked);
		assertEquals(Map.of("INTAKE", 1), openCases(pair.create()));
		assertEquals("OWNER_CONFIRMED", blockOk(sale, lead).path("status").asString());
		available(lead, pair.create().spaceIds(), "VACANT");
		assertMeetsTheHomeElsewhere(pair);
	}

	/** The create chose its target while the link ran, and met both the home at its own address and the link. */
	@Test
	void link_completesWhileTheHomeIsAskedAlready_oneCase() throws Exception {
		String address = unique("Ward Lock Asked");
		Landlord landlord = landlord(Path.ACCOUNT);
		Passed earlier = flat(address, landlord);
		readyToComplete(earlier);
		String home = completed(earlier.leadId()).path("propertyId").asString();
		Passed create = flat(address, landlord(Path.ACCOUNT));
		Passed link = flat(address, landlord);
		readyToLink(link, home);

		Result linked = stoppedAt(BEFORE_THE_WARD, completion(link),
				() -> assertEquals("CASE_OPEN", createTarget(create.leadId(), null).body().path("status").asString()));

		assertCompleted(linked);
		assertEquals(Map.of("ADDRESS", 1, "INTAKE", 1), openCases(create));
		assertEquals("CASE_OPEN", blockOk(sale, create.leadId()).path("status").asString());
	}

	/** Misses are counted from the log (intake spec R-2): one line each, which names the ward and nothing of the lead. */
	@Test
	void lockMiss_eitherKind_409_andOneLineWithTheWardAlone() throws Exception {
		Pair pair = pair(Path.ACCOUNT);
		Callable<Result> creating = completion(pair.create());
		Callable<Result> linking = completion(pair.link());
		Logger logger = (Logger) LoggerFactory.getLogger(IntakeCompletionService.class);
		ListAppender<ILoggingEvent> lines = new ListAppender<>();
		lines.start();
		logger.addAppender(lines);

		try (Hold ward = new Hold("select pg_advisory_xact_lock(?, hashtext(?))", WARD_LOCK_NAMESPACE, WARD)) {
			assertRefused(409, "CONCURRENT_MODIFICATION", creating.call());
			assertRefused(409, "CONCURRENT_MODIFICATION", linking.call());
		}
		finally {
			logger.detachAppender(lines);
		}

		String line = "WARD_LOCK_MISS ward=" + WARD;
		assertEquals(List.of(line, line), lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
		assertEquals(List.of(Level.INFO, Level.INFO), lines.list.stream().map(ILoggingEvent::getLevel).toList());
		assertCompleted(linking.call());
	}

	// ==================== what does not need the lock ====================

	@Test
	void link_repeatedWhileTheWardIsHeld_storedResult() throws Exception {
		Pair pair = pair(Path.ACCOUNT);
		Callable<Result> linking = completion(pair.link());
		JsonNode stored = assertCompleted(linking.call());

		try (Hold ward = new Hold("select pg_advisory_xact_lock(?, hashtext(?))", WARD_LOCK_NAMESPACE, WARD)) {
			assertEquals(stored, assertCompleted(linking.call()));
		}
	}

	@Test
	void link_twoWards_sideBySide() throws Exception {
		Passed first = pair(Path.ACCOUNT).link();
		Passed second = pair(Path.ACCOUNT).link();
		jdbc.update("update inventory_intakes set ward_code = ? where lead_id = ?", SurveyApiTestSupport.OTHER_WARD, second.leadId());
		Callable<Result> here = completion(first);
		Callable<Result> elsewhere = completion(second);

		Result stopped = stoppedAt(BEFORE_THE_CODES, here, () -> assertCompleted(elsewhere.call()));

		assertCompleted(stopped);
	}
}
