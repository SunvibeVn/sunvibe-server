package vn.sunvibe.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.core.annotation.SecurityAnnotationScanner;
import org.springframework.security.core.annotation.SecurityAnnotationScanners;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.ServletContextResource;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;
import org.springframework.web.util.ServletRequestPathUtils;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;

/**
 * Every annotated handler of the running application asks for a staff role (SV-207), except on the paths of
 * {@link #WITHOUT_STAFF_ROLE} (SV-423); under {@code /api/v1/staff} there is no exemption. Registration is public and
 * the security chain asks a path it does not name for a sign-in only, so {@code @PreAuthorize} on the method or its
 * controller is what keeps a customer out. The routes come from Spring's handler mappings and not from class or package
 * names, so a new module, a path built from a constant and a method added beside annotated ones are all seen; the
 * annotation is found the way method security finds it. The actuator has a mapping of its own and no annotated handler:
 * {@code HealthEndpointApiTest} holds it.
 * {@link PresentationLayerArchTest} reads the expressions of some modules more closely, but passes a controller that has
 * no annotation. The class has the annotations of {@code BrokerageOpenInViewTest}, so it needs no database and shares
 * that context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StaffRouteRoleTest {

	private static final String STAFF = "/api/v1/staff";

	/**
	 * The paths whose handlers need no staff role, and why. A new handler elsewhere needs a staff role or, as a decision
	 * of its feature, a line here; a line no handler needs any more has to go. The chain opens the public and auth paths
	 * one by one, so there a new handler is red until the chain names it. It asks every path of {@code /me} for a sign-in
	 * alone, which a customer has, so each of its resources has a line.
	 */
	private static final List<Exempt> WITHOUT_STAFF_ROLE = List.of(
			new Exempt("/api/v1/public/**", Caller.ANYBODY, "forms and reads for visitors without an account"),
			new Exempt("/api/v1/auth/**", Caller.ANYBODY, "sign-in, registration and password reset come before a session"),
			new Exempt("/api/v1/me", Caller.SIGNED_IN, "the caller's own account"),
			new Exempt("/api/v1/me/verification/phone/**", Caller.SIGNED_IN, "the caller verifies their own phone"),
			new Exempt("/api/v1/me/email/**", Caller.SIGNED_IN, "the caller binds their own email"),
			new Exempt("/api/v1/me/password/change", Caller.SIGNED_IN, "the caller changes their own password"),
			new Exempt("/api/v1/me/sessions/logout-all", Caller.SIGNED_IN, "the caller ends their own sessions"),
			new Exempt("/api/v1/me/property-confirmations/**", Caller.SIGNED_IN, "an owner answers what was sent to them"),
			new Exempt("/api/v1/me/brokerage-agreements/**", Caller.SIGNED_IN, "an owner answers what was sent to them"),
			new Exempt("/v3/api-docs/**", Caller.ANYBODY, "the API description"),
			new Exempt("/v3/api-docs.yaml", Caller.SIGNED_IN, "the API description"),
			new Exempt("/swagger-ui.html", Caller.SIGNED_IN, "the redirect to the Swagger page"),
			new Exempt("/error", Caller.SIGNED_IN, "the container's error answer; the chain lets the error dispatch pass"));

	/** The scanner Spring Security builds for {@code @PreAuthorize}: the method first, then its class. */
	private static final SecurityAnnotationScanner<PreAuthorize> PRE_AUTHORIZE =
			SecurityAnnotationScanners.requireUnique(PreAuthorize.class);

	private static final Set<String> STAFF_ROLES =
			RoleName.STAFF.stream().map(RoleName::name).collect(Collectors.toUnmodifiableSet());

	private static final AnonymousAuthenticationToken ANONYMOUS = new AnonymousAuthenticationToken("test", "anonymous",
			AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

	/** Method security works through a subclass proxy, which cannot override such a method. */
	private static final int NOT_PROXIED = Modifier.PRIVATE | Modifier.STATIC | Modifier.FINAL;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private SecurityFilterChain chain;

	@Autowired
	private RoleHierarchy roleHierarchy;

	@Test
	void handlers_everyOneOutsideTheList_asksForAStaffRole() {
		List<Route> others = routes().stream().filter(route -> exemptionsOf(route).isEmpty()).toList();

		assertThat(problems(others))
				.as("handlers that ask for no staff role, on a path that WITHOUT_STAFF_ROLE does not name").isEmpty();
		assertThat(withoutProxy(others))
				.as("controllers without the proxy that enforces their annotations").isEmpty();
	}

	@Test
	void exemptions_eachIsNeededByAHandler() {
		Set<Exempt> needed = routes().stream().filter(route -> problem(route.handler()).isPresent())
				.flatMap(route -> exemptionsOf(route).stream()).collect(Collectors.toSet());

		assertThat(WITHOUT_STAFF_ROLE.stream().filter(exemption -> !needed.contains(exemption)))
				.as("lines of WITHOUT_STAFF_ROLE that no handler needs: remove them").isEmpty();
		assertThat(routes().stream().flatMap(route -> route.mapping().getPatternValues().stream()).distinct()
				.filter(path -> WITHOUT_STAFF_ROLE.stream().filter(exemption -> exemption.covers(path)).count() > 1))
				.as("paths that two lines of WITHOUT_STAFF_ROLE cover: keep one line").isEmpty();
	}

	/**
	 * The security chain and the list agree on who reaches these handlers, with a sample value for each path variable: a
	 * visitor passes on the verbs of a handler for anybody, and on no verb at all of one for signed-in callers.
	 */
	@Test
	void exemptions_theSecurityChainLetsInWhomTheyName() {
		assertThat(routes().stream()
				.flatMap(route -> exemptionsOf(route).stream()
						.filter(exemption -> !anonymousPasses(route, exemption.caller())
								.equals(Set.of(exemption.caller() == Caller.ANYBODY)))
						.map(exemption -> route.mapping() + " " + route.handler() + ": listed as " + exemption)))
				.as("handlers the security chain lets other callers reach than WITHOUT_STAFF_ROLE says").isEmpty();
		assertThat(context.getBeansOfType(WebSecurityCustomizer.class).keySet())
				.as("a customizer can take paths out of the security chain, which this rule would not see").isEmpty();
	}

	@Test
	void staffHandlers_everyOne_asksForAStaffRole() {
		List<Route> routes = staffRoutes(routes());

		assertThat(routes.stream().map(route -> route.handler().getBeanType().getPackageName().split("\\.")[2]))
				.as("the modules whose staff handlers were read")
				.contains("auth", "property", "acquisition", "survey", "brokerage", "listing");
		assertThat(problems(routes)).as("staff handlers that do not ask for a staff role").isEmpty();
		assertThat(withoutProxy(routes))
				.as("staff controllers without the proxy that enforces their annotations").isEmpty();
	}

	/**
	 * The scan sees what runs under the test profile. A controller that a condition or a profile leaves out here, or a
	 * functional route, which has no method to annotate, would pass unseen.
	 */
	@Test
	void controllersOfTheApplication_allRunHere_andNoFunctionalRoute() {
		Set<String> running = routes().stream().map(route -> route.handler().getBeanType().getName())
				.collect(Collectors.toSet());
		List<String> controllers = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe").stream()
				.filter(type -> type.isMetaAnnotatedWith(Controller.class))
				.filter(type -> !type.isInterface() && !type.getModifiers().contains(JavaModifier.ABSTRACT))
				.map(JavaClass::getName).toList();

		assertThat(controllers).isNotEmpty();
		assertThat(controllers.stream().filter(controller -> !running.contains(controller)))
				.as("controllers that do not run under the test profile, so the staff role rule cannot read their routes:"
						+ " switch them on for the tests")
				.isEmpty();
		assertThat(context.getBeansOfType(RouterFunction.class).keySet())
				.as("functional routes have no method to annotate, so the staff role rule cannot read them:"
						+ " check their paths and name the bean here")
				.isEmpty();
	}

	/**
	 * What answers without a handler method has no annotation to read: only the static files packaged with the
	 * application do, all behind one servlet.
	 */
	@Test
	void otherMappings_servePackagedFilesOnly() throws Exception {
		for (AbstractUrlHandlerMapping mapping : context.getBeansOfType(AbstractUrlHandlerMapping.class).values()) {
			assertThat(handlers(mapping).entrySet().stream().filter(entry -> !servesPackagedFiles(entry.getValue())))
					.as("paths answered by something else than a controller or a packaged file, which no role rule reads")
					.isEmpty();
		}
		assertThat(((WebApplicationContext) context).getServletContext().getServletRegistrations())
				.as("servlets beside Spring's own, which no role rule reads").containsOnlyKeys("dispatcherServlet");
	}

	/** No other role passes a staff rule through the role hierarchy. */
	@Test
	void roleHierarchy_onlyStaffRolesReachAStaffRole() {
		Set<String> staffAuthorities = STAFF_ROLES.stream().map("ROLE_"::concat).collect(Collectors.toSet());

		assertThat(Stream.of(RoleName.values()).filter(role -> !RoleName.STAFF.contains(role))
				.filter(role -> roleHierarchy
						.getReachableGrantedAuthorities(AuthorityUtils.createAuthorityList("ROLE_" + role.name())).stream()
						.anyMatch(authority -> staffAuthorities.contains(authority.getAuthority()))))
				.as("roles outside RoleName.STAFF that the hierarchy gives a staff role").isEmpty();
	}

	/** A role that registration gives, or that an owner holds, is no staff role, whatever the enum's set says one day. */
	@Test
	void staffRoles_noneIsACustomersOrOwners() {
		assertThat(RoleName.STAFF).doesNotContainAnyElementsOf(RoleName.SELF_REGISTRATION)
				.doesNotContain(RoleName.OWNER, RoleName.LANDLORD, RoleName.USER);
	}

	/** One path, verb, method name and parameter count, told apart by the body they take: neither hides the other. */
	@Test
	void problems_overloadsOnOnePath_bothAreRead() throws Exception {
		Route guarded = overload("application/json", String.class);
		Route open = overload("multipart/form-data", byte[].class);

		assertThat(problems(staffRoutes(List.of(guarded, open)))).hasSize(1);
		assertThat(problems(staffRoutes(List.of(open, guarded)))).hasSize(1);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/staff", "/api/v1/staff/leads", "/api/v1/staff/leads/{id}", "/api/v1/staff/**",
			"/api/v1/{area}/leads", "/api/**", "/{*path}", "/api/v1/st*/leads" })
	void reachesStaff_aPatternThatCanMatchAStaffPath_isRead(String pattern) {
		assertThat(reachesStaff(pattern)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/me", "/api/v1/public/listings/{code}", "/api/v1/staffing", "/error", "/", "/{code}",
			"/api/{version}/ping" })
	void reachesStaff_anotherPath_isNot(String pattern) {
		assertThat(reachesStaff(pattern)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/me", "/api/v1/me/sessions", "/api/v1/me/{id}/confirm" })
	void covers_aPathUnderTheExemption_isCovered(String pattern) {
		assertThat(new Exempt("/api/v1/me/**", Caller.SIGNED_IN, "").covers(pattern)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/menu", "/api/v1/{area}", "/api/v1/{area}/sessions", "/api/v1/**", "/{*path}",
			"/api/v1", "/me", "" })
	void covers_aPathThatOnlyLooksLikeItOrReachesFurther_isNot(String pattern) {
		assertThat(new Exempt("/api/v1/me/**", Caller.SIGNED_IN, "").covers(pattern)).isFalse();
	}

	/** A second path outside the list opens the handler there. */
	@Test
	void exemptionsOf_aHandlerWithAPathOutsideTheList_isNotExempt() throws Exception {
		HandlerMethod handler = new HandlerMethod(new ByMethod(), ByMethod.class.getDeclaredMethod("withoutAnnotation"));

		assertThat(exemptionsOf(new Route(RequestMappingInfo.paths("/api/v1/me/email/things").build(), handler))).hasSize(1);
		assertThat(exemptionsOf(new Route(
				RequestMappingInfo.paths("/api/v1/me/email/things", "/api/v1/things").build(), handler)))
				.isEmpty();
	}

	@ParameterizedTest
	@CsvSource({ "staffRole, false", "withoutAnnotation, true", "signedIn, true", "customer, true",
			"staffOrCustomer, true", "staffOrAnybody, true", "hidden, true", "shared, true", "fixed, true" })
	void problem_controllerAnnotatedMethodByMethod_onlyAStaffRolePasses(String method, boolean open) throws Exception {
		assertThat(problem(new HandlerMethod(new ByMethod(), ByMethod.class.getDeclaredMethod(method))).isPresent())
				.isEqualTo(open);
	}

	@ParameterizedTest
	@CsvSource({ "withoutAnnotation, false", "signedIn, true" })
	void problem_annotatedController_coversAMethodWithoutItsOwn(String method, boolean open) throws Exception {
		assertThat(problem(new HandlerMethod(new ByClass(), ByClass.class.getDeclaredMethod(method))).isPresent())
				.isEqualTo(open);
	}

	/** Every annotated handler, whichever mapping bean holds it. */
	private List<Route> routes() {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(mapping -> mapping.getHandlerMethods().entrySet().stream())
				.map(entry -> new Route(entry.getKey(), entry.getValue())).toList();
	}

	/**
	 * The handlers by path. Spring keeps those of {@code /} and {@code /*} outside the map, the second one without a
	 * getter, so the mapping is asked who answers a path that nothing names.
	 */
	private static Map<String, Object> handlers(AbstractUrlHandlerMapping mapping) throws Exception {
		Map<String, Object> handlers = new HashMap<>(mapping.getHandlerMap());
		Optional.ofNullable(mapping.getRootHandler()).ifPresent(handler -> handlers.put("/", handler));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/a-path-that-nothing-names");
		ServletRequestPathUtils.parseAndCache(request);
		Optional.ofNullable(mapping.getHandler(request)).ifPresent(answer -> handlers.put("/*", answer.getHandler()));
		return handlers;
	}

	/** Files of the class path or the web application, not a folder of the machine such as a media store. */
	private static boolean servesPackagedFiles(Object handler) {
		return handler instanceof ResourceHttpRequestHandler files && files.getLocations().stream()
				.allMatch(place -> place instanceof ClassPathResource || place instanceof ServletContextResource);
	}

	private static List<Route> staffRoutes(List<Route> routes) {
		return routes.stream()
				.filter(route -> route.mapping().getPatternValues().stream().anyMatch(StaffRouteRoleTest::reachesStaff))
				.toList();
	}

	private static List<String> problems(List<Route> routes) {
		return routes.stream()
				.flatMap(route -> problem(route.handler())
						.map(found -> route.mapping() + " " + route.handler() + ": " + found).stream())
				.sorted().toList();
	}

	/** The names of the controllers whose bean is not the proxy of method security. */
	private static List<String> withoutProxy(List<Route> routes) {
		return routes.stream().map(route -> route.handler().createWithResolvedBean().getBean())
				.filter(controller -> !AopUtils.isAopProxy(controller)).map(controller -> controller.getClass().getName())
				.distinct().toList();
	}

	/** The exemptions that cover the handler; none when one of its paths lies outside the list. */
	private static List<Exempt> exemptionsOf(Route route) {
		Set<String> patterns = route.mapping().getPatternValues();
		boolean covered = patterns.stream()
				.allMatch(pattern -> WITHOUT_STAFF_ROLE.stream().anyMatch(exemption -> exemption.covers(pattern)));
		return !covered ? List.of() : WITHOUT_STAFF_ROLE.stream()
				.filter(exemption -> patterns.stream().anyMatch(exemption::covers)).toList();
	}

	/** What the security chain answers a visitor on the handler's paths: on its own verbs, or on every verb. */
	private Set<Boolean> anonymousPasses(Route route, Caller caller) {
		Collection<RequestMethod> verbs = caller == Caller.ANYBODY ? route.mapping().getMethodsCondition().getMethods()
				: List.of(RequestMethod.values());
		return route.mapping().getPatternValues().stream().map(pattern -> pattern.replaceAll("\\{[^/]*}", "x"))
				.flatMap(path -> verbs.stream().map(verb -> anonymousPasses(verb.name(), path)))
				.collect(Collectors.toSet());
	}

	/** Asks the rules of the chain themselves; a request outside the chain passes, and so does one without an answer. */
	private boolean anonymousPasses(String verb, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(verb, path);
		if (!chain.matches(request)) {
			return true;
		}
		AuthorizationFilter filter = chain.getFilters().stream().filter(AuthorizationFilter.class::isInstance)
				.map(AuthorizationFilter.class::cast).findFirst().orElseThrow();
		AuthorizationResult result = filter.getAuthorizationManager().authorize(() -> ANONYMOUS, request);
		return result == null || result.isGranted();
	}

	/** Whether the pattern can match a staff path, segment by segment; a variable or wildcard matches any segment. */
	private static boolean reachesStaff(String pattern) {
		String[] staff = STAFF.split("/");
		String[] segments = pattern.split("/");
		for (int i = 1; i < staff.length; i++) {
			if (i >= segments.length) {
				return false;
			}
			if (segments[i].equals("**") || segments[i].startsWith("{*")) {
				return true;
			}
			if (!segments[i].matches(".*[{*?].*") && !segments[i].equals(staff[i])) {
				return false;
			}
		}
		return true;
	}

	/** What is wrong with the handler's role rule; empty when only staff roles pass it. */
	private static Optional<String> problem(HandlerMethod handler) {
		PreAuthorize rule = PRE_AUTHORIZE.scan(handler.getMethod(), handler.getBeanType());
		if (rule == null) {
			return Optional.of("no @PreAuthorize on the method or its controller");
		}
		if ((handler.getMethod().getModifiers() & NOT_PROXIED) != 0) {
			return Optional.of("a private, static or final method, where @PreAuthorize is not enforced");
		}
		Set<String> roles = PresentationLayerArchTest.rolesOf(rule.value()).orElse(Set.of());
		return !roles.isEmpty() && STAFF_ROLES.containsAll(roles) ? Optional.empty()
				: Optional.of("@PreAuthorize(\"" + rule.value() + "\") is no plain list of the staff roles "
						+ new TreeSet<>(STAFF_ROLES));
	}

	private static Route overload(String consumes, Class<?> body) throws NoSuchMethodException {
		return new Route(RequestMappingInfo.paths(STAFF + "/things").methods(RequestMethod.POST).consumes(consumes).build(),
				new HandlerMethod(new ByMethod(), ByMethod.class.getDeclaredMethod("create", body)));
	}

	private record Route(RequestMappingInfo mapping, HandlerMethod handler) {
	}

	/** Whom the security chain lets through to a handler that asks for no staff role. */
	private enum Caller { ANYBODY, SIGNED_IN }

	/** One path, or with {@code /**} at its end the path and everything below it. */
	private record Exempt(String path, Caller caller, String reason) {

		/** Compares the pattern as it is written, so a variable or wildcard that reaches further is not covered. */
		boolean covers(String pattern) {
			String root = path.endsWith("/**") ? path.substring(0, path.length() - 3) : null;
			return root == null ? pattern.equals(path) : pattern.equals(root) || pattern.startsWith(root + "/");
		}
	}

	/** Plain classes, no controllers: only their annotations are read. */
	private static final class ByMethod {

		@PreAuthorize("hasAnyRole('SALE','LISTING_REVIEWER')")
		void staffRole() {
		}

		void withoutAnnotation() {
		}

		@PreAuthorize("isAuthenticated()")
		void signedIn() {
		}

		@PreAuthorize("hasRole('CUSTOMER')")
		void customer() {
		}

		@PreAuthorize("hasAnyRole('SALE','CUSTOMER')")
		void staffOrCustomer() {
		}

		@PreAuthorize("hasRole('SALE') or true")
		void staffOrAnybody() {
		}

		@PreAuthorize("hasRole('SALE')")
		private void hidden() {
		}

		@PreAuthorize("hasRole('SALE')")
		static void shared() {
		}

		@PreAuthorize("hasRole('SALE')")
		final void fixed() {
		}

		@PreAuthorize("hasRole('SALE')")
		void create(String json) {
		}

		void create(byte[] file) {
		}
	}

	@PreAuthorize("hasRole('ADMIN')")
	private static final class ByClass {

		void withoutAnnotation() {
		}

		@PreAuthorize("isAuthenticated()")
		void signedIn() {
		}
	}
}
