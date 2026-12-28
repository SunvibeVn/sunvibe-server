package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.model.user.vo.PhoneNumber;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.application.usecase.PropertyCreateUseCase;
import vn.sunvibe.property.core.application.usecase.PropertyFindByIdUseCase;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.property.enums.PropertyType;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

/**
 * Characterization tests for {@code POST /api/v1/properties}: they record what the endpoint does
 * today, end to end (HTTP, security, mapper, use case, JPA on PostgreSQL), including behavior that later waves change.
 * auth-roles BR-5..BR-8, E-1..E-3: only SALE, SALE_LEADER, SALES_MANAGER and ADMIN (and
 * SUPER_ADMIN through the role hierarchy) may create; every caller names the owner, who must be able to sign in
 * and must not be staff/admin, and gets OWNER (audited, the creator is the actor). The caller is never the owner.
 * property-units US-3, BR-8, BR-10..BR-12, E-1: a create also stores the canonical unit and the
 * ownership of the named owner in the same transaction. The API is unchanged, so the cases of the sections above
 * are untouched; the units and ownership section below adds three.
 * <p>
 * Users are created through the auth domain repository and log in through {@code POST /api/v1/auth/login},
 * so every request carries a real access token. Tokens and passwords are never printed.
 * <p>
 * Every 500 answers the same {@code INTERNAL_ERROR} body, so those tests also check the server log for the
 * exception that caused it. The database name below must stay unique to this class: the phone and code
 * sequences restart with each class and would collide in a shared database.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			// the legacy route is off by default (SV-217); these cases pin what it does where it is opened
			"app.property.direct-create.enabled=true" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PropertyCreateCharacterizationTest {

	private static final String ENDPOINT = "/api/v1/properties";
	private static final String DEFAULT_CITY = "Đà Nẵng";
	/** Seeded by R__property_master_data.sql: rule categories 1-6, amenity types 1-4 (groups) and 10+. */
	private static final List<Integer> RULE_IDS = List.of(1, 2);
	private static final List<Integer> AMENITY_IDS = List.of(10, 11);
	private static final int UNKNOWN_MASTER_ID = 9999;
	/** What the columns of properties hold; the description is TEXT, so its number is a technical ceiling. */
	private static final Map<String, Integer> TEXT_BOUNDS = Map.of("title", 255, "description", 10_000, "street", 255,
			"ward", 100, "district", 100, "city", 100, "postalCode", 20);
	/** ADR-006: 26 characters, Crockford base32. */
	private static final String ULID = "^[0-9A-HJKMNP-TV-Z]{26}$";

	private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger(1);
	private static final AtomicInteger CODE_SEQUENCE = new AtomicInteger(100001);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private vn.sunvibe.auth.core.infrastructure.audit.AuthAuditWriter auditWriter;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private PropertyCreateUseCase creates;

	@Autowired
	private PropertyFindByIdUseCase readBacks;

	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private final JsonMapper json = JsonMapper.builder().build();

	// Callers (logged in)
	private TestUser admin;
	private TestUser superAdmin;
	private TestUser sale;
	private TestUser saleLeader;
	private TestUser salesManager;
	private TestUser manager;
	private TestUser landlordA;
	private TestUser tenant;
	// Owners only (never log in)
	private TestUser landlordB;
	private TestUser unverifiedLandlord;

	/** {@code secret} is the password before {@link #logIn}, the access token after. */
	private record TestUser(String userId, String username, String secret) {
		@Override
		public String toString() {
			// Keeps the token out of any assertion message or log line
			return "TestUser[" + username + "]";
		}
	}

	private record Result(int status, JsonNode body, String rawBody) {
	}

	@BeforeAll
	void checkMasterDataAndLogIn() throws Exception {
		assertEquals(RULE_IDS.size(), countIds("rule_categories", RULE_IDS),
				"rule categories not seeded (was PropertyMasterDataInitializer removed?)");
		assertEquals(AMENITY_IDS.size(), countIds("amenity_types", AMENITY_IDS),
				"amenity types not seeded (was PropertyMasterDataInitializer removed?)");
		assertEquals(0, countIds("rule_categories", List.of(UNKNOWN_MASTER_ID)));
		assertEquals(0, countIds("amenity_types", List.of(UNKNOWN_MASTER_ID)));

		// 8 logins + 2 in the login_* tests: within the 10 per minute per IP limit on POST /api/v1/auth/login
		admin = logIn(createUser(UserStatus.ACTIVE, "ADMIN"));
		superAdmin = logIn(createUser(UserStatus.ACTIVE, "SUPER_ADMIN"));
		sale = logIn(createUser(UserStatus.ACTIVE, "SALE"));
		saleLeader = logIn(createUser(UserStatus.ACTIVE, "SALE_LEADER"));
		salesManager = logIn(createUser(UserStatus.ACTIVE, "SALES_MANAGER"));
		manager = logIn(createUser(UserStatus.ACTIVE, "MANAGER"));
		landlordA = logIn(createUser(UserStatus.ACTIVE, "LANDLORD", "OWNER"));
		// A self-registered account: TENANT + CUSTOMER (auth-roles BR-3)
		tenant = logIn(createUser(UserStatus.ACTIVE, "TENANT", "CUSTOMER"));
		landlordB = createUser(UserStatus.ACTIVE, "LANDLORD", "OWNER");
		unverifiedLandlord = createUser(UserStatus.PENDING, "LANDLORD");
	}

	@AfterAll
	void closeHttpClient() {
		http.close();
	}

	// ==================== C1 ====================

	@Test
	void create_adminWithImagesAmenitiesAndRules_returns201AndStoresAllRows() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("city", "Hồ Chí Minh");
		body.put("ruleCategories", RULE_IDS);
		body.put("amenityTypes", AMENITY_IDS);
		body.put("images", List.of(
				image("https://cdn.example.test/a.jpg", true, 0),
				image("https://cdn.example.test/b.jpg", false, 1)));

		Result result = post(admin, body);

		assertEquals(201, result.status(), result.rawBody());
		JsonNode response = result.body();
		String id = response.path("id").asString();
		assertFalse(id.isBlank(), "response id");
		assertEquals(code, response.path("propertyCode").asString());
		assertEquals("Căn hộ test W2", response.path("title").asString());
		assertEquals("Hồ Chí Minh", response.path("city").asString());
		assertEquals("STUDIO", response.path("propertyType").asString());
		assertEquals(0, new BigDecimal("5000000").compareTo(response.path("monthlyPrice").decimalValue()));
		assertEquals("AVAILABLE", response.path("status").asString());
		assertEquals(landlordA.userId(), response.path("ownerId").asString());
		assertEquals(admin.userId(), response.path("createdBy").asString(),
				"createdBy is the caller's user id, which authentication.getName() also gave (auth-email-access A-5)");
		assertEquals(2, response.path("imageCount").asInt());
		assertEquals(2, response.path("ruleCount").asInt());
		assertEquals(2, response.path("amenityCount").asInt());
		assertEquals("Property created successfully", response.path("message").asString());
		assertFalse(response.path("createdAt").isMissingNode() || response.path("createdAt").isNull(), "createdAt");

		Map<String, Object> row = propertyRow(code);
		assertEquals(id, row.get("ID"));
		assertEquals(landlordA.userId(), row.get("OWNER_ID"), "an ADMIN names the owner in the request body");
		assertEquals(admin.userId(), row.get("CREATED_BY"), "created_by stores the user id");
		assertEquals(admin.userId(), row.get("UPDATED_BY"));
		assertEquals("AVAILABLE", row.get("STATUS"));
		assertEquals("Hồ Chí Minh", row.get("CITY"));
		assertEquals("STUDIO", row.get("PROPERTY_TYPE"));
		assertEquals(2, countWherePropertyId("property_images", id));
		assertEquals(2, countWherePropertyId("property_amenity", id));
		assertEquals(2, countWherePropertyId("property_rules", id));
		assertEquals(1, jdbc.queryForObject(
				"select count(*) from property_images where property_id = ? and is_primary = true", Integer.class, id));
		assertEquals(Set.of(10, 11), Set.copyOf(jdbc.queryForList(
				"select amenity_type_id from property_amenity where property_id = ?", Integer.class, id)));
		assertEquals(Set.of(1, 2), Set.copyOf(jdbc.queryForList(
				"select rule_category_id from property_rules where property_id = ?", Integer.class, id)));
		// The master values copied into the rule and amenity rows (seed R__property_master_data.sql)
		assertEquals(Map.of("rule_name", "PETS", "category", "PETS", "description", "Pet policy", "severity", "HIGH"),
				jdbc.queryForMap("select rule_name, category, description, severity from property_rules"
						+ " where property_id = ? and rule_category_id = 1", id));
		assertEquals(Map.of("amenity_name", "WiFi", "category", "General Amenities",
						"description", "Wireless internet connection", "level_of_need", "STANDARD", "is_included", true),
				jdbc.queryForMap("select amenity_name, category, description, level_of_need, is_included"
						+ " from property_amenity where property_id = ? and amenity_type_id = 10", id));
		assertEquals(Map.of("amenity_name", "Air Conditioner", "category", "Bedroom"),
				jdbc.queryForMap("select amenity_name, category from property_amenity"
						+ " where property_id = ? and amenity_type_id = 11", id));
		assertEquals(Set.of(admin.userId()), Set.copyOf(jdbc.queryForList(
				"select uploaded_by from property_images where property_id = ?", String.class, id)),
				"image uploaded_by is the user id too");
	}

	/**
	 * Why the direct create keeps open-in-view (SV-173): its two use cases share the session of the request, so the answer is
	 * what the create put there and not the row. {@code createdAt} shows it in every answer, with the digits of the server's
	 * clock below the microsecond, which the column does not keep.
	 */
	@Test
	void readBack_withTheSessionOfTheRequest_answersWhatTheCreateStoredThere() {
		withASessionForTheRequest(() -> {
			PropertyId id = createdWithEverything();
			LocalDateTime stored = createdAt(id);
			jdbc.update("update properties set title = 'Changed since' where id = ?", id.getValue());

			Property answered = readBacks.execute(id);

			assertEquals("Read back", answered.getTitle(), "the session answers, not the row: the title was changed there");
			assertTrue(Duration.between(stored, answered.getCreatedAt()).abs().compareTo(Duration.ofNanos(1000)) < 0,
					"at most the rounding of the column apart");
			assertCounts(answered);
			return null;
		});
	}

	/** Without that session the same read takes the row, its images, rules and amenities in its own transaction. */
	@Test
	void readBack_withoutASessionForTheRequest_answersTheRow() {
		PropertyId id = createdWithEverything();
		jdbc.update("update properties set title = 'Changed since' where id = ?", id.getValue());

		Property answered = readBacks.execute(id);

		assertEquals("Changed since", answered.getTitle());
		assertEquals(createdAt(id), answered.getCreatedAt());
		assertCounts(answered);
	}

	private static void assertCounts(Property property) {
		assertEquals(List.of(2, 2, 2), List.of(property.getImages().size(), property.getAppliedRules().size(),
				property.getAmenities().size()));
	}

	private LocalDateTime createdAt(PropertyId id) {
		return jdbc.queryForObject("select created_at from properties where id = ?", LocalDateTime.class, id.getValue());
	}

	private PropertyId createdWithEverything() {
		return creates.execute(new PropertyCreateCommand(uniqueCode(), "Read back", null, "1 Bạch Đằng", "Thạch Thang",
				"Hải Châu", null, null, null, null, PropertyType.STUDIO, 1, 1, 35.5, new BigDecimal("5000000"),
				new BigDecimal("5000000"), 6, landlordB.userId(), admin.userId(), admin.userId(), RULE_IDS, AMENITY_IDS,
				List.of(new PropertyCreateCommand.ImageData("https://cdn.example.test/a.jpg", "key/0", null, true, 0),
						new PropertyCreateCommand.ImageData("https://cdn.example.test/b.jpg", "key/1", null, false, 1))));
	}

	/** One EntityManager bound to the thread from before the first transaction to after the last, as open-in-view does. */
	private <T> T withASessionForTheRequest(Supplier<T> request) {
		try (EntityManager session = entityManagerFactory.createEntityManager()) {
			TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(session));
			try {
				return request.get();
			} finally {
				TransactionSynchronizationManager.unbindResource(entityManagerFactory);
			}
		}
	}

	@Test
	void create_validBody_storesNoAvailabilityAndNoPriceRows() throws Exception {
		// No availability is built any more (the property_availability table is retired, property-units BR-13) and
		// PropertyEntityMapper.toEntity maps no price history, so nothing reaches those tables.
		String code = uniqueCode();

		Result result = post(admin, validBody(code, landlordA.userId()));

		assertEquals(201, result.status(), result.rawBody());
		String id = result.body().path("id").asString();
		assertEquals(0, countWherePropertyId("property_availability", id));
		assertEquals(0, countWherePropertyId("property_prices", id));
	}

	// ========== C2 / C3: who may create (auth-roles BR-5) and the owner (auth-roles BR-6..BR-8) ==========

	/**
	 * auth-roles BR-5, BR-8: SALE creates for a customer, who becomes the owner and gets OWNER, audited with SALE as
	 * actor.
	 */
	@Test
	void create_saleForACustomer_returns201StoresThatOwnerAndGrantsOwner() throws Exception {
		TestUser owner = createUser(UserStatus.ACTIVE, "TENANT", "CUSTOMER");
		String code = uniqueCode();

		Result result = post(sale, validBody(code, owner.userId()));

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(owner.userId(), result.body().path("ownerId").asString());
		assertEquals(sale.userId(), result.body().path("createdBy").asString());
		Map<String, Object> row = propertyRow(code);
		assertEquals(owner.userId(), row.get("OWNER_ID"), "the caller never becomes the owner");
		assertEquals(sale.userId(), row.get("CREATED_BY"));
		assertEquals(Set.of("TENANT", "CUSTOMER", "OWNER"), roles(owner.userId()));
		assertEquals(List.of("role=OWNER;actorUserId=" + sale.userId()), ownerGrantAudit(owner.userId()));
	}

	/** auth-roles BR-5 (W6-5): SALE_LEADER, SALES_MANAGER and SUPER_ADMIN (role hierarchy, BR-4) may create too. */
	@Test
	void create_saleLeaderSalesManagerAndSuperAdmin_return201AndGrantOwner() throws Exception {
		for (TestUser caller : List.of(saleLeader, salesManager, superAdmin)) {
			TestUser owner = createUser(UserStatus.ACTIVE, "CUSTOMER");
			String code = uniqueCode();

			Result result = post(caller, validBody(code, owner.userId()));

			assertEquals(201, result.status(), caller + ": " + result.rawBody());
			assertEquals(owner.userId(), propertyRow(code).get("OWNER_ID"));
			assertEquals(Set.of("CUSTOMER", "OWNER"), roles(owner.userId()));
		}
	}

	/** auth-roles BR-8: an owner who already holds OWNER is not granted again (no audit row). */
	@Test
	void create_ownerAlreadyHoldsOwner_returns201WithoutANewGrant() throws Exception {
		String code = uniqueCode();

		Result result = post(sale, validBody(code, landlordB.userId()));

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(Set.of("LANDLORD", "OWNER"), roles(landlordB.userId()));
		assertTrue(ownerGrantAudit(landlordB.userId()).isEmpty());
	}

	/** auth-roles BR-5, E-1 (W6-5): LANDLORD lost create access (it was allowed before). */
	@Test
	void create_landlord_returns403AndStoresNothing() throws Exception {
		String code = uniqueCode();

		Result result = post(landlordA, validBody(code, landlordB.userId()));

		assertEquals(403, result.status(), result.rawBody());
		assertEquals("FORBIDDEN", result.body().path("code").asString());
		assertEquals(0, countPropertiesWithCode(code));
	}

	/**
	 * auth-roles BR-5, E-1: MANAGER (old role, not dual-granted to SALES_MANAGER) and TENANT + CUSTOMER cannot create.
	 */
	@Test
	void create_managerOrTenantCustomer_returns403AndStoresNothing() throws Exception {
		for (TestUser caller : List.of(manager, tenant)) {
			String code = uniqueCode();

			Result result = post(caller, validBody(code, landlordB.userId()));

			assertEquals(403, result.status(), caller + ": " + result.rawBody());
			assertEquals(0, countPropertiesWithCode(code));
		}
	}

	/** auth-roles BR-6, E-2 (W6-6): every caller must name the owner. */
	@Test
	void create_saleWithoutOwnerId_returns400AndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, null);
		body.remove("ownerId");

		Result result = post(sale, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Set.of("ownerId"), validationErrors(result.body()).keySet());
		assertEquals(0, countPropertiesWithCode(code));
	}

	/** auth-roles BR-6, E-2 */
	@Test
	void create_adminWithoutOwnerId_returns400AndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, null);
		body.remove("ownerId");

		Result result = post(admin, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Set.of("ownerId"), validationErrors(result.body()).keySet());
		assertEquals(0, countPropertiesWithCode(code));
	}

	/** auth-roles BR-6, E-2 */
	@Test
	void create_adminWithBlankOwnerId_returns400AndStoresNothing() throws Exception {
		String code = uniqueCode();

		Result result = post(admin, validBody(code, "   "));

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Set.of("ownerId"), validationErrors(result.body()).keySet());
		assertEquals(0, countPropertiesWithCode(code));
	}

	/** auth-roles BR-7, E-3: unknown owner -> 422; the id is never echoed. */
	@Test
	void create_adminWithUnknownOwnerId_returns422AndStoresNothing() throws Exception {
		String code = uniqueCode();
		String unknownOwnerId = "01JUNKNOWNOWNER00000000000";

		Result result = post(admin, validBody(code, unknownOwnerId));

		assertEquals(422, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("ownerId", "Referenced owner was not found."), validationErrors(result.body()));
		assertFalse(result.rawBody().contains(unknownOwnerId), "the response must not echo the owner id");
		assertEquals(0, countPropertiesWithCode(code));
	}

	/**
	 * auth-roles BR-7, E-3 (W6-7): a staff owner (here SALE) or a locked owner -> 422, nothing stored, no OWNER
	 * granted.
	 */
	@Test
	void create_staffOrLockedOwner_returns422AndGrantsNothing() throws Exception {
		TestUser staffOwner = createUser(UserStatus.ACTIVE, "SALE");
		TestUser lockedOwner = createUser(UserStatus.LOCK, "CUSTOMER");
		for (TestUser owner : List.of(staffOwner, lockedOwner)) {
			String code = uniqueCode();

			Result result = post(admin, validBody(code, owner.userId()));

			assertEquals(422, result.status(), owner + ": " + result.rawBody());
			assertEquals(Map.of("ownerId", "Referenced owner was not found."), validationErrors(result.body()));
			assertEquals(0, countPropertiesWithCode(code));
			assertFalse(roles(owner.userId()).contains("OWNER"));
			assertTrue(ownerGrantAudit(owner.userId()).isEmpty());
		}
	}

	/**
	 * auth-roles BR-6, BR-7: a caller who names themselves is checked like anyone else; staff is never an eligible
	 * owner.
	 */
	@Test
	void create_saleNamesThemselves_returns422() throws Exception {
		String code = uniqueCode();

		Result result = post(sale, validBody(code, sale.userId()));

		assertEquals(422, result.status(), result.rawBody());
		assertEquals(0, countPropertiesWithCode(code));
	}

	/** auth-roles BR-7: "active" means the account may sign in, so a PENDING account counts. */
	@Test
	void create_adminWithOwnerIdOfUnverifiedUser_returns201AndStoresThatOwner() throws Exception {
		String code = uniqueCode();

		Result result = post(admin, validBody(code, unverifiedLandlord.userId()));

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(unverifiedLandlord.userId(), propertyRow(code).get("OWNER_ID"));
		assertTrue(roles(unverifiedLandlord.userId()).contains("OWNER"));
	}

	// ==================== C4 / C5: access ====================

	@Test
	void create_tenant_returns403WithSecurityBodyAndStoresNothing() throws Exception {
		String code = uniqueCode();

		Result result = post(tenant, validBody(code, tenant.userId()));

		assertEquals(403, result.status(), result.rawBody());
		assertEquals("FORBIDDEN", result.body().path("code").asString());
		assertEquals("You do not have permission to access this resource.", result.body().path("message").asString());
		assertTrue(result.body().path("path").isMissingNode(), "no request path in the body (SV-030)");
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_withoutToken_returns401JsonBodyAndStoresNothing() throws Exception {
		String code = uniqueCode();

		Result result = post(null, validBody(code, landlordA.userId()));

		assertEquals(401, result.status(), result.rawBody());
		assertEquals("UNAUTHORIZED", result.body().path("code").asString());
		assertEquals("Authentication is required.", result.body().path("message").asString());
		assertTrue(result.body().path("path").isMissingNode(), "no request path in the body (SV-030)");
		assertEquals(0, countPropertiesWithCode(code));
	}

	// ==================== C6 - C11: validation and errors ====================

	@Test
	void create_missingTitle_returns400ValidationEnvelope() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.remove("title");

		Result result = post(admin, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("title", "Title cannot be null"), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_duplicatePropertyCode_returns409AndKeepsTheFirstRow() throws Exception {
		String code = uniqueCode();
		assertEquals(201, post(admin, validBody(code, landlordA.userId())).status());

		Result result = post(admin, validBody(code, landlordB.userId()));

		assertEquals(409, result.status(), result.rawBody());
		assertEquals(1, countPropertiesWithCode(code));
		assertEquals(landlordA.userId(), propertyRow(code).get("OWNER_ID"));
	}

	@Test
	void create_unknownAmenityId_returns422AndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("amenityTypes", List.of(10, UNKNOWN_MASTER_ID));

		Result result = post(admin, body);

		assertEquals(422, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("amenityTypes", "Referenced master data was not found."), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_unknownRuleCategoryId_returns422AndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("ruleCategories", List.of(UNKNOWN_MASTER_ID));

		Result result = post(admin, body);

		assertEquals(422, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("ruleCategories", "Referenced master data was not found."), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_propertyCodeWithTooFewDigits_returns400WithFieldErrorAndStoresNothing() throws Exception {
		assertPropertyCodeRejectedWith400("WT-CRT-1", "Property code must follow the format XX-XXX-001.");
	}

	@Test
	void create_lowerCasePropertyCode_returns400WithFieldErrorAndStoresNothing() throws Exception {
		assertPropertyCodeRejectedWith400("wt-crt-001", "Property code must follow the format XX-XXX-001.");
	}

	@Test
	void create_cityOmitted_storesDaNang() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		assertFalse(body.containsKey("city"));

		Result result = post(admin, body);

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(DEFAULT_CITY, result.body().path("city").asString());
		assertEquals(DEFAULT_CITY, propertyRow(code).get("CITY"));
	}

	@Test
	void create_invalidPropertyType_returns400WithFieldErrorAndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("propertyType", "CASTLE");

		Result result = post(admin, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("type", "Invalid property type."), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_imageWithBlankUrl_returns400WithFieldErrorAndStoresNothing() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("images", List.of(image("", true, 0)));

		Result result = post(admin, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("images[0].imageUrl", "ImageUrl cannot be null"), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	@Test
	void create_zeroMonthlyPriceAndZeroBedrooms_returns400WithBothFieldErrors() throws Exception {
		String code = uniqueCode();
		Map<String, Object> body = validBody(code, landlordA.userId());
		body.put("monthlyPrice", 0);
		body.put("bedrooms", 0);

		Result result = post(admin, body);

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of(
				"monthlyPrice", "MonthlyPrice must be > 0",
				"bedrooms", "Bedrooms must be > 0"), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	// ==================== Bounds of the request (SV-097) ====================

	/** Every text at the length its column holds is stored: the bounds refuse nothing that fits. */
	@Test
	void create_everyValueAtItsBound_returns201() throws Exception {
		String code = "WT-CRT-" + "0".repeat(37) + CODE_SEQUENCE.getAndIncrement();
		assertEquals(50, code.length());
		Map<String, Object> body = validBody(code, landlordA.userId());
		TEXT_BOUNDS.forEach((field, longest) -> body.put(field, "ă".repeat(longest)));
		body.put("monthlyPrice", new BigDecimal("999999999999999"));
		body.put("depositPrice", 1);
		body.put("squareMeters", new BigDecimal("99999.9"));
		body.put("latitude", -90);
		body.put("longitude", 180);
		Map<String, Object> image = image("u".repeat(2048), false, 1);
		image.put("imageKey", "k".repeat(500));
		image.put("caption", "ă".repeat(255));
		body.put("images", List.of(image));

		Result result = post(admin, body);

		assertEquals(201, result.status(), result.rawBody());
		assertEquals(0, new BigDecimal("999999999999999").compareTo((BigDecimal) propertyRow(code).get("MONTHLY_PRICE")));
	}

	@Test
	void create_textLongerThanItsBound_returns400OnThatField() throws Exception {
		Map<String, Integer> bounds = new LinkedHashMap<>(TEXT_BOUNDS);
		bounds.put("propertyType", 50);
		bounds.put("ownerId", 36);

		for (Map.Entry<String, Integer> bound : bounds.entrySet()) {
			assertRefusedOn(bound.getKey(), bound.getKey(), "x".repeat(bound.getValue() + 1));
		}
		// Well formed, so only its length is wrong
		assertRefusedOn("propertyCode", "propertyCode", "WT-CRT-" + "0".repeat(44));
	}

	/** PostgreSQL stores no U+0000. */
	@Test
	void create_textWithNulCharacter_returns400OnThatField() throws Exception {
		for (String field : List.of("title", "description", "street", "ward", "district", "city", "postalCode",
				"ownerId")) {
			assertRefusedOn(field, field, "A\u0000B");
		}
		for (String field : List.of("imageUrl", "imageKey", "caption")) {
			Map<String, Object> image = image("https://cdn.example.test/a.jpg", true, 0);
			image.put(field, "A\u0000B");

			assertRefusedOn("images[0]." + field, "images", List.of(image));
		}
	}

	@Test
	void create_numberOutOfItsBounds_returns400OnThatField() throws Exception {
		for (String price : List.of("monthlyPrice", "depositPrice")) {
			for (String value : List.of("1000000000000000", "5000000.5", "5000000.0", "1E+50000000",
					"1E+2147483647", "1E-50000000")) {
				assertRefusedOn(price, price, new BigDecimal(value));
			}
		}
		for (Object value : List.of(new BigDecimal("1E+400"), 100000, "NaN")) {
			assertRefusedOn("squareMeters", "squareMeters", value);
		}
		for (Object value : List.of(90.1, -90.1, new BigDecimal("1E+400"), "NaN")) {
			assertRefusedOn("latitude", "latitude", value);
		}
		for (Object value : List.of(180.1, -180.1, new BigDecimal("-1E+400"), "NaN")) {
			assertRefusedOn("longitude", "longitude", value);
		}
	}

	@Test
	void create_listTooLongOrWithNull_returns400OnThatField() throws Exception {
		for (String list : List.of("ruleCategories", "amenityTypes", "images")) {
			assertRefusedOn(list, list, Collections.nCopies(101, null));
			assertRefusedOn(list + "[0]", list, Collections.singletonList(null));
		}
	}

	@Test
	void create_imageTextLongerThanItsBound_returns400OnThatField() throws Exception {
		for (Map.Entry<String, Integer> bound : Map.of("imageUrl", 2048, "imageKey", 500, "caption", 255).entrySet()) {
			Map<String, Object> image = image("https://cdn.example.test/a.jpg", true, 0);
			image.put(bound.getKey(), "x".repeat(bound.getValue() + 1));

			assertRefusedOn("images[0]." + bound.getKey(), "images", List.of(image));
		}
	}

	/** Refused by the request's own rules on {@code errorField}, and nothing is stored. */
	private void assertRefusedOn(String errorField, String field, Object value) throws Exception {
		Map<String, Object> body = validBody(uniqueCode(), landlordA.userId());
		body.put(field, value);
		int before = countRows("properties");

		Result result = post(admin, body);

		assertEquals(400, result.status(), field + ": " + result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertTrue(result.body().path("errors").valueStream()
				.anyMatch(error -> errorField.equals(error.path("field").asString())), result.rawBody());
		assertEquals(before, countRows("properties"), field);
	}

	@Test
	void login_missingCredentials_returns400ValidationEnvelope() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri("/api/v1/auth/login"))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{}"))
						.build(),
				HttpResponse.BodyHandlers.ofString());
		Result result = new Result(response.statusCode(), json.readTree(response.body()), response.body());

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of(
				"email", "Enter an email.",
				"password", "Password is mandatory."), validationErrors(result.body()));
	}

	@Test
	void login_malformedJson_returns400() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri("/api/v1/auth/login"))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{"))
						.build(),
				HttpResponse.BodyHandlers.ofString());

		assertEquals(400, response.statusCode(), response.body());
	}

	// ==================== Framework errors (D-AI-1) ====================

	/** A body that is not JSON is the client's error: 415 with the accepted types, not 500. */
	@Test
	void create_textPlainBody_returns415WithAcceptHeader() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri(ENDPOINT))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "text/plain")
						.header("Authorization", "Bearer " + admin.secret())
						.POST(HttpRequest.BodyPublishers.ofString("not json"))
						.build(),
				HttpResponse.BodyHandlers.ofString());
		JsonNode body = json.readTree(response.body());

		assertEquals(415, response.statusCode(), response.body());
		assertErrorBody("MALFORMED_REQUEST", "UNSUPPORTED_MEDIA_TYPE", body);
		assertTrue(response.headers().firstValue("Accept").orElse("").contains("application/json"),
				response.headers().map().toString());
	}

	/** Another method on the create path: 405 naming the allowed one, not 500. */
	@Test
	void create_putMethod_returns405WithAllowHeader() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri(ENDPOINT))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "application/json")
						.header("Authorization", "Bearer " + admin.secret())
						.PUT(HttpRequest.BodyPublishers.ofString("{}"))
						.build(),
				HttpResponse.BodyHandlers.ofString());
		JsonNode body = json.readTree(response.body());

		assertEquals(405, response.statusCode(), response.body());
		assertErrorBody("METHOD_NOT_ALLOWED", "METHOD_NOT_ALLOWED", body);
		assertEquals("POST", response.headers().firstValue("Allow").orElse(""));
	}

	/** A path with no endpoint, for a signed-in caller: 404, not 500. */
	@Test
	void get_unknownPath_returns404() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri("/api/v1/properties-unknown"))
						.timeout(REQUEST_TIMEOUT)
						.header("Authorization", "Bearer " + admin.secret())
						.GET()
						.build(),
				HttpResponse.BodyHandlers.ofString());
		JsonNode body = json.readTree(response.body());

		assertEquals(404, response.statusCode(), response.body());
		assertErrorBody("NOT_FOUND", "RESOURCE_NOT_FOUND", body);
	}

	/** A body that cannot be read: 400, and nothing of it comes back. */
	@Test
	void create_unreadableBody_returns400() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri(ENDPOINT))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "application/json")
						.header("Authorization", "Bearer " + admin.secret())
						.POST(HttpRequest.BodyPublishers.ofString("{\"title\":"))
						.build(),
				HttpResponse.BodyHandlers.ofString());

		assertEquals(400, response.statusCode(), response.body());
		assertErrorBody("MALFORMED_REQUEST", "BAD_REQUEST", json.readTree(response.body()));
	}

	/** ADR-010: a code in words, no entry, the correlation id, and nothing else. */
	private static void assertErrorBody(String code, String message, JsonNode body) {
		assertEquals(Set.of("code", "message", "errors", "correlationId"), Set.copyOf(body.propertyNames()), body.toString());
		assertEquals("\"" + code + "\"", body.path("code").toString());
		assertEquals(message, body.path("message").asString());
		assertEquals("[]", body.path("errors").toString());
		assertFalse(body.path("correlationId").asString().isBlank(), body.toString());
	}

	// ==================== Units and ownership ====================

	/**
	 * W8-10 (property-units US-3 AC-1, BR-4, BR-5, BR-8, BR-10, BR-12, BR-14): a successful create also stores exactly
	 * one canonical unit and one unverified ownership. Their foreign keys to properties only hold if the property is
	 * saved first.
	 */
	@Test
	void create_validBody_storesTheCanonicalUnitAndTheOwnership() throws Exception {
		String code = uniqueCode();

		Result result = post(admin, validBody(code, landlordA.userId()));

		assertEquals(201, result.status(), result.rawBody());
		String id = result.body().path("id").asString();

		List<Map<String, Object>> units = jdbc.queryForList("select * from units where property_id = ?", id);
		assertEquals(1, units.size(), "exactly one unit");
		Map<String, Object> unit = units.getFirst();
		assertEquals(code, unit.get("unit_code"), "the canonical unit takes the property code");
		assertEquals("STUDIO", unit.get("unit_type"));
		assertEquals(1, unit.get("bedrooms"));
		assertEquals(1, unit.get("bathrooms"));
		assertEquals(35.5, unit.get("area_sqm"));
		assertEquals("AVAILABLE", unit.get("availability_state"));
		assertEquals(0L, unit.get("version"));
		assertTrue(((String) unit.get("id")).matches(ULID), "unit id is a ULID: " + unit.get("id"));

		List<Map<String, Object>> ownerships = jdbc.queryForList(
				"select * from property_ownerships where property_id = ?", id);
		assertEquals(1, ownerships.size(), "exactly one ownership");
		Map<String, Object> ownership = ownerships.getFirst();
		assertEquals(landlordA.userId(), ownership.get("user_id"));
		assertEquals("OWNER", ownership.get("relation_type"));
		assertEquals("UNVERIFIED", ownership.get("verification_state"));
		assertNull(ownership.get("valid_to"));
		assertTrue(((String) ownership.get("id")).matches(ULID), "ownership id is a ULID: " + ownership.get("id"));
		// Compared in SQL, so no zone of the JVM or the session can shift the day (a create late in the evening)
		assertEquals(Boolean.TRUE, jdbc.queryForObject(
				"select o.valid_from = cast(p.created_at as date) from property_ownerships o"
						+ " join properties p on p.id = o.property_id where o.property_id = ?", Boolean.class, id),
				"valid_from is the date of properties.created_at");

		assertEquals(0L, jdbc.queryForObject("select version from properties where id = ?", Long.class, id));
	}

	/**
	 * W8-11 (property-units US-3 AC-3, BR-12, E-1): a create that is refused stores no unit and no ownership. The
	 * rollback after the property was saved (the owner turns ineligible at grant time) is
	 * PropertyCreateRollbackPostgresTest.
	 */
	@Test
	void create_failingRequests_storeNoUnitAndNoOwnership() throws Exception {
		String codeA = uniqueCode();
		assertEquals(201, post(admin, validBody(codeA, landlordA.userId())).status());
		int unitsBefore = countRows("units");
		int ownershipsBefore = countRows("property_ownerships");

		// 403: LANDLORD may not create (auth-roles BR-5)
		assertPostStatus(403, landlordA, validBody(uniqueCode(), landlordB.userId()));
		// 400: SALE names no owner (auth-roles BR-6)
		Map<String, Object> withoutOwner = validBody(uniqueCode(), null);
		withoutOwner.remove("ownerId");
		assertPostStatus(400, sale, withoutOwner);
		// 409: the code of the first create again
		assertPostStatus(409, admin, validBody(codeA, landlordB.userId()));
		// 422: unknown master data
		Map<String, Object> unknownAmenity = validBody(uniqueCode(), landlordA.userId());
		unknownAmenity.put("amenityTypes", List.of(10, UNKNOWN_MASTER_ID));
		assertPostStatus(422, admin, unknownAmenity);
		// 422: a staff account (here SALE) is not an eligible owner (auth-roles BR-7)
		assertPostStatus(422, admin, validBody(uniqueCode(), sale.userId()));

		assertEquals(unitsBefore, countRows("units"), "no unit stored by a refused create");
		assertEquals(ownershipsBefore, countRows("property_ownerships"), "no ownership stored by a refused create");
	}

	/**
	 * W8-15 (property-units BR-11, Q-9, auth-roles Q-6): revoking OWNER through the role admin API keeps the ownership
	 * row and properties.owner_id as they were: the role is a permission to use the system, the ownership a fact.
	 */
	@Test
	void create_thenOwnerRoleRevoked_keepsTheOwnership() throws Exception {
		TestUser owner = createUser(UserStatus.ACTIVE, "TENANT", "CUSTOMER");
		String code = uniqueCode();
		Result result = post(admin, validBody(code, owner.userId()));
		assertEquals(201, result.status(), result.rawBody());
		String id = result.body().path("id").asString();
		assertEquals(Set.of("TENANT", "CUSTOMER", "OWNER"), roles(owner.userId()), "the create granted OWNER");
		Map<String, Object> ownershipBefore = jdbc.queryForMap(
				"select * from property_ownerships where property_id = ?", id);

		int status = delete(admin, "/api/v1/staff/users/" + owner.userId() + "/roles/OWNER");

		assertEquals(204, status);
		assertEquals(Set.of("TENANT", "CUSTOMER"), roles(owner.userId()), "OWNER is revoked");
		assertEquals(ownershipBefore, jdbc.queryForMap(
				"select * from property_ownerships where property_id = ?", id), "the ownership row is unchanged");
		assertEquals(owner.userId(), propertyRow(code).get("OWNER_ID"), "owner_id is unchanged");
	}

	// ==================== Helpers ====================

	private void assertPropertyCodeRejectedWith400(String code, String expectedMessage) throws Exception {
		Result result = post(admin, validBody(code, landlordA.userId()));

		assertEquals(400, result.status(), result.rawBody());
		assertEquals("Validation failed.", result.body().path("message").asString());
		assertEquals(Map.of("propertyCode", expectedMessage), validationErrors(result.body()));
		assertEquals(0, countPropertiesWithCode(code));
	}

	private void assertPostStatus(int expectedStatus, TestUser caller, Map<String, Object> body) throws Exception {
		Result result = post(caller, body);

		assertEquals(expectedStatus, result.status(), caller + ": " + result.rawBody());
	}

	/** Saved through the auth repository; PENDING keeps the phone unverified. The password is kept for logIn. */
	private TestUser createUser(UserStatus status, String... roles) {
		String username = "09" + String.format("%08d", PHONE_SEQUENCE.getAndIncrement());
		String password = UUID.randomUUID().toString();
		Instant now = AppClock.currentUTC();

		AppUser user = AppUser.createWithPhone(
				UserId.create(ulidGenerator.generateId()),
				"W6 " + String.join(" ", roles),
				PhoneNumber.create(username),
				Password.create(passwordEncoder.encode(password)),
				ProfileImage.create(null),
				null,
				new HashSet<>(Set.of(roles)),
				now);
		if (status != UserStatus.PENDING) {
			user.verifyPhone(now);
			user.setUserStatus(status);
		}
		AppUser saved = userRepository.create(user);
		return new TestUser(saved.getId().getValue(), username, password);
	}

	/** The same user with an access token in place of the password. */
	private TestUser logIn(TestUser user) throws Exception {
		HttpResponse<String> login = http.send(
				HttpRequest.newBuilder(uri("/api/v1/auth/login"))
						.timeout(REQUEST_TIMEOUT)
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(
								json.writeValueAsString(Map.of("username", user.username(), "password", user.secret()))))
						.build(),
				HttpResponse.BodyHandlers.ofString());
		// The login body holds the token, so it is never put in the failure message
		assertEquals(200, login.statusCode(), "login failed for " + user + ", status " + login.statusCode());
		String accessToken = json.readTree(login.body()).path("accessToken").asString();
		assertFalse(accessToken.isBlank(), "login returned no access token for " + user);

		return new TestUser(user.userId(), user.username(), accessToken);
	}

	private Set<String> roles(String userId) {
		return Set.copyOf(jdbc.queryForList(
				"select r.name from user_roles ur join roles r on r.id = ur.role_id where ur.user_id = ?", String.class,
				userId));
	}

	private List<String> ownerGrantAudit(String userId) {
		assertTrue(auditWriter.awaitIdle(java.time.Duration.ofSeconds(10)), "the audit writer stayed busy");
		return jdbc.queryForList(
				"select details from auth_audit_events where event_type = 'ROLE_GRANTED' and user_id = ?", String.class,
				userId);
	}

	private Result post(TestUser caller, Map<String, Object> body) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(uri(ENDPOINT))
				.timeout(REQUEST_TIMEOUT)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		if (caller != null) {
			request.header("Authorization", "Bearer " + caller.secret());
		}
		HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
		String raw = response.body();
		JsonNode parsed = raw == null || raw.isBlank() ? json.missingNode() : json.readTree(raw);
		return new Result(response.statusCode(), parsed, "status " + response.statusCode() + ", body " + raw);
	}

	/** DELETE with the caller's bearer token; the status is all the callers need. */
	private int delete(TestUser caller, String path) throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(uri(path))
						.timeout(REQUEST_TIMEOUT)
						.header("Authorization", "Bearer " + caller.secret())
						.DELETE()
						.build(),
				HttpResponse.BodyHandlers.ofString());
		return response.statusCode();
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	/** PropertyCode only accepts {@code ^[A-Z]{2}-[A-Z]{3}-\d{3,}$} (e.g. DA-APT-001). */
	private static String uniqueCode() {
		return "WT-CRT-" + CODE_SEQUENCE.getAndIncrement();
	}

	/** Every required field, valid; no city, rules, amenities or images. */
	private static Map<String, Object> validBody(String propertyCode, String ownerId) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("propertyCode", propertyCode);
		body.put("title", "Căn hộ test W2");
		body.put("description", "Characterization test property");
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
		body.put("ownerId", ownerId);
		return body;
	}

	private static Map<String, Object> image(String url, boolean primary, int displayOrder) {
		Map<String, Object> image = new LinkedHashMap<>();
		image.put("imageUrl", url);
		image.put("imageKey", "key/" + displayOrder);
		image.put("caption", "caption " + displayOrder);
		image.put("isPrimary", primary);
		image.put("displayOrder", displayOrder);
		return image;
	}

	private static Map<String, String> validationErrors(JsonNode body) {
		Map<String, String> errors = new LinkedHashMap<>();
		List<String> fields = new ArrayList<>();
		for (JsonNode error : body.path("errors")) {
			fields.add(error.path("field").asString());
			errors.put(error.path("field").asString(), error.path("message").asString());
		}
		assertEquals(fields.size(), errors.size(), "one error per field: " + fields);
		return errors;
	}

	private Map<String, Object> propertyRow(String propertyCode) {
		return jdbc.queryForMap("select * from properties where property_code = ?", propertyCode);
	}

	private int countPropertiesWithCode(String propertyCode) {
		return jdbc.queryForObject("select count(*) from properties where property_code = ?", Integer.class, propertyCode);
	}

	private int countRows(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}

	private int countIds(String table, List<Integer> ids) {
		String placeholders = String.join(", ", ids.stream().map(id -> "?").toList());
		return jdbc.queryForObject("select count(*) from " + table + " where id in (" + placeholders + ")",
				Integer.class, ids.toArray());
	}

	private int countWherePropertyId(String table, String propertyId) {
		return jdbc.queryForObject("select count(*) from " + table + " where property_id = ?", Integer.class, propertyId);
	}
}
