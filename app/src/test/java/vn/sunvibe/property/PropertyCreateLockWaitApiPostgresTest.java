package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * How long the direct create of a property waits for the row of its owner, which another transaction holds (SV-472), with
 * three seconds for the wait here. The create turns what it does not expect into a 500; this is no such error. A context of
 * its own, because the direct create and the intake never run together. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			"app.property.direct-create.enabled=true",
			"app.command.lock-wait=3s",
			"app.command.bound=7s" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class PropertyCreateLockWaitApiPostgresTest {

	private static final String CODE = "WT-LCK-001";
	private static final String TITLE = "Lock wait home";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private DataSource dataSource;

	private final ScheduledExecutorService releases = Executors.newSingleThreadScheduledExecutor();
	private AcquisitionApiTestSupport api;
	private TestUser sale;
	private TestUser owner;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		sale = api.logIn(api.createUser("Create Wait Sale", UserStatus.ACTIVE, "SALE"));
		owner = api.createUser("Create Wait Owner", UserStatus.ACTIVE, "CUSTOMER");
	}

	@AfterAll
	void stopReleases() {
		releases.shutdownNow();
	}

	@Test
	void create_ownerRowHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(CapturedOutput output)
			throws Exception {
		int logged = output.getAll().length();

		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			try (PreparedStatement lock = held.prepareStatement("select id from users where id = ? for update")) {
				lock.setString(1, owner.userId());
				assertTrue(lock.executeQuery().next(), "there is no row to hold");
			}
			// A create without a limit ends then, so that a red run shows how long it waited
			ScheduledFuture<?> letGo = releases.schedule(() -> {
				held.rollback();
				return null;
			}, 12, TimeUnit.SECONDS);
			long start = System.nanoTime();
			Result refused = create();
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();
			if (letGo.cancel(false)) {
				held.rollback();
			}

			assertEquals(503, refused.status(), "after " + millis + " ms: " + refused.rawBody());
			assertEquals("CHANGE_IN_PROGRESS", refused.body().path("code").asString());
			assertEquals("2", refused.header("Retry-After"));
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
		}
		for (String table : List.of("properties", "units", "property_ownerships")) {
			assertEquals(0, jdbc.queryForObject("select count(*) from " + table, Integer.class), table);
		}
		List<String> lines = output.getAll().substring(logged).lines()
				.filter(line -> line.contains("WARN") || line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains(
				"A property creation was refused: a row it needs was held for too long")).count(), lines.toString());
		assertTrue(lines.stream().noneMatch(line -> line.contains("Unexpected error") || line.contains(CODE) || line.contains(TITLE)),
				lines.toString());
		assertFalse(output.getAll().substring(logged).contains("Caused by:"), "no stack trace");

		Result again = create();
		assertEquals(201, again.status(), again.rawBody());
	}

	private Result create() throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("propertyCode", CODE);
		body.put("title", TITLE);
		body.put("street", "1 Bạch Đằng");
		body.put("ward", "Thạch Thang");
		body.put("district", "Hải Châu");
		body.put("propertyType", "STUDIO");
		body.put("bedrooms", 1);
		body.put("bathrooms", 1);
		body.put("squareMeters", 35.5);
		body.put("monthlyPrice", 5000000);
		body.put("depositPrice", 5000000);
		body.put("minRentMonths", 6);
		body.put("ownerId", owner.userId());
		return api.post(sale, "/api/v1/properties", body);
	}
}
