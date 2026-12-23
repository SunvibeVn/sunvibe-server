package vn.sunvibe.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.SecurityAnnotationScanner;
import org.springframework.security.core.annotation.SecurityAnnotationScanners;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;

/**
 * Every annotated handler of the running application under {@code /api/v1/staff} asks for a staff role (SV-207).
 * Registration is public and the security chain asks these paths for a sign-in only, one path excepted, so
 * {@code @PreAuthorize} on the method or its controller is what keeps a customer out. The routes come from Spring's
 * handler mappings and not from class or package names, so a new module, a path built from a constant and a method added
 * beside annotated ones are all seen; the annotation is found the way method security finds it.
 * {@link PresentationLayerArchTest} reads the expressions of some modules more closely, but passes a controller that has
 * no annotation. The class has the annotations of {@code BrokerageOpenInViewTest}, so it needs no database and shares
 * that context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StaffRouteRoleTest {

	private static final String STAFF = "/api/v1/staff";

	/** The scanner Spring Security builds for {@code @PreAuthorize}: the method first, then its class. */
	private static final SecurityAnnotationScanner<PreAuthorize> PRE_AUTHORIZE =
			SecurityAnnotationScanners.requireUnique(PreAuthorize.class);

	private static final Set<String> STAFF_ROLES =
			RoleName.STAFF.stream().map(RoleName::name).collect(Collectors.toUnmodifiableSet());

	/** Method security works through a subclass proxy, which cannot override such a method. */
	private static final int NOT_PROXIED = Modifier.PRIVATE | Modifier.STATIC | Modifier.FINAL;

	@Autowired
	private ApplicationContext context;

	@Test
	void staffHandlers_everyOne_asksForAStaffRole() {
		List<Route> routes = staffRoutes(routes());

		assertThat(routes.stream().map(route -> route.handler().getBeanType().getPackageName().split("\\.")[2]))
				.as("the modules whose staff handlers were read")
				.contains("auth", "property", "acquisition", "survey", "brokerage", "listing");
		assertThat(problems(routes)).as("staff handlers that do not ask for a staff role").isEmpty();
		assertThat(routes.stream().map(route -> route.handler().createWithResolvedBean().getBean())
				.filter(controller -> !AopUtils.isAopProxy(controller)).map(controller -> controller.getClass().getName()))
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
