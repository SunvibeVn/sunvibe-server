package vn.sunvibe.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.SecurityAnnotationScanner;
import org.springframework.security.core.annotation.SecurityAnnotationScanners;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.ActiveProfiles;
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
 * Every handler of the running application under {@code /api/v1/staff} asks for a staff role (SV-207). Registration is
 * public and the security chain asks these paths for a sign-in only, so {@code @PreAuthorize} on the method or its
 * controller is what keeps a customer out. The routes come from Spring's handler mappings and not from class or package
 * names, so a new module, a path built from a constant and a method added beside annotated ones are all seen; the
 * annotation is found the way method security finds it. {@link PresentationLayerArchTest} reads the expressions of some
 * modules more closely, but passes a controller that has no annotation. The annotations of {@code BrokerageOpenInViewTest},
 * so no database is needed and its context is reused.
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

	@Autowired
	private ApplicationContext context;

	@Test
	void staffHandlers_everyOne_asksForAStaffRole() {
		Map<String, HandlerMethod> handlers = staffHandlers();

		assertThat(handlers.values().stream().map(handler -> handler.getBeanType().getPackageName().split("\\.")[2]))
				.as("the modules whose staff handlers were read")
				.contains("auth", "property", "acquisition", "survey", "brokerage", "listing");
		assertThat(handlers.entrySet().stream()
				.flatMap(route -> problem(route.getValue()).map(found -> route.getKey() + ": " + found).stream()))
				.as("staff handlers that do not ask for a staff role")
				.isEmpty();
	}

	/**
	 * The scan sees what runs under the test profile. A controller that a condition or a profile leaves out here, or a
	 * functional route, which has no method to annotate, would pass unseen.
	 */
	@Test
	void controllersOfTheApplication_allRunHere_andNoFunctionalRoute() {
		Set<String> running = mappings().values().stream().map(handler -> handler.getBeanType().getName())
				.collect(Collectors.toSet());
		List<String> controllers = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe").stream()
				.filter(type -> type.isMetaAnnotatedWith(Controller.class))
				.filter(type -> !type.isInterface() && !type.getModifiers().contains(JavaModifier.ABSTRACT))
				.map(JavaClass::getName).toList();

		assertThat(controllers).isNotEmpty().allSatisfy(controller -> assertThat(running).contains(controller));
		assertThat(context.getBeansOfType(RouterFunction.class)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/staff", "/api/v1/staff/leads", "/api/v1/staff/leads/{id}", "/api/v1/staff/**",
			"/api/v1/{area}/leads", "/api/**", "/{*path}", "/api/v1/st*/leads" })
	void reachesStaff_aPatternThatCanMatchAStaffPath_isRead(String pattern) {
		assertThat(reachesStaff(pattern)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/v1/me", "/api/v1/public/listings/{code}", "/api/v1/staffing", "/error", "/" })
	void reachesStaff_anotherPath_isNot(String pattern) {
		assertThat(reachesStaff(pattern)).isFalse();
	}

	@ParameterizedTest
	@CsvSource({ "staffRole, false", "withoutAnnotation, true", "signedIn, true", "customer, true",
			"staffOrCustomer, true", "staffOrAnybody, true" })
	void problem_controllerAnnotatedMethodByMethod_onlyAStaffRolePasses(String method, boolean open) {
		assertThat(problem(handler(new ByMethod(), method)).isPresent()).isEqualTo(open);
	}

	@ParameterizedTest
	@CsvSource({ "withoutAnnotation, false", "signedIn, true" })
	void problem_annotatedController_coversAMethodWithoutItsOwn(String method, boolean open) {
		assertThat(problem(handler(new ByClass(), method)).isPresent()).isEqualTo(open);
	}

	private Map<String, HandlerMethod> staffHandlers() {
		Map<String, HandlerMethod> handlers = new TreeMap<>();
		mappings().forEach((mapping, handler) -> mapping.getPatternValues().stream()
				.filter(StaffRouteRoleTest::reachesStaff)
				.forEach(pattern -> handlers.put(mapping.getMethodsCondition().getMethods() + " " + pattern + " "
						+ handler.getShortLogMessage(), handler)));
		return handlers;
	}

	/** Every annotated handler, whichever mapping bean holds it. */
	private Map<RequestMappingInfo, HandlerMethod> mappings() {
		return context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
				.flatMap(mapping -> mapping.getHandlerMethods().entrySet().stream())
				.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first));
	}

	/** Whether the pattern can match a staff path: its text up to the first variable or wildcard decides. */
	private static boolean reachesStaff(String pattern) {
		String literal = pattern.split("[{*?]", 2)[0];
		return pattern.equals(STAFF) || literal.startsWith(STAFF + "/")
				|| literal.length() < pattern.length() && (STAFF + "/").startsWith(literal);
	}

	/** What is wrong with the handler's role rule; empty when only staff roles pass it. */
	private static Optional<String> problem(HandlerMethod handler) {
		PreAuthorize rule = PRE_AUTHORIZE.scan(handler.getMethod(), handler.getBeanType());
		if (rule == null) {
			return Optional.of("no @PreAuthorize on the method or its controller");
		}
		Set<String> roles = PresentationLayerArchTest.rolesOf(rule.value()).orElse(Set.of());
		return !roles.isEmpty() && STAFF_ROLES.containsAll(roles) ? Optional.empty()
				: Optional.of("@PreAuthorize(\"" + rule.value() + "\") is no plain list of the staff roles "
						+ new TreeSet<>(STAFF_ROLES));
	}

	private static HandlerMethod handler(Object controller, String name) {
		try {
			Method method = controller.getClass().getDeclaredMethod(name);
			return new HandlerMethod(controller, method);
		} catch (NoSuchMethodException e) {
			throw new IllegalArgumentException(name, e);
		}
	}

	/** Not a {@code @Controller}: the test context scans this package and would serve it. */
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
