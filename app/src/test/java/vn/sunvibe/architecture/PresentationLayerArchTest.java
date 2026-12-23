package vn.sunvibe.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/**
 * Rules of the presentation layer that hold for more than one module: no feature core lets it reach infrastructure
 * (SV-107 INF-13; the {@code *LayerArchTest} of each module holds the other directions), and the role expressions of the
 * staff controllers name known roles only (SV-283). {@link StaffRouteRoleTest} holds the rule
 * that every staff handler has such an expression at all (SV-207).
 */
class PresentationLayerArchTest {

	private static final String CORE = "vn.sunvibe.*.core";

	/**
	 * The modules this rule covers. Their public and owner controllers carry no {@code @PreAuthorize}, so it says nothing
	 * about them. Listing also serves LISTING_REVIEWER; brokerage names the same four roles but is not covered yet.
	 */
	private static final String[] STAFF_MODULES = {"vn.sunvibe.acquisition.core..", "vn.sunvibe.property.core..",
			"vn.sunvibe.survey.core.."};

	/**
	 * The roles a role expression of {@link #STAFF_MODULES} names today. Opening an endpoint to another role is a
	 * decision of its feature, so it changes this line on purpose.
	 */
	private static final Set<String> STAFF_ROLES = Set.of("SALE", "SALE_LEADER", "SALES_MANAGER", "ADMIN");

	/** {@code hasRole('A')} or {@code hasAnyRole('A','B')}, and nothing around it. */
	private static final Pattern ROLE_EXPRESSION =
			Pattern.compile("hasRole\\('\\w+'\\)|hasAnyRole\\('\\w+'(?:\\s*,\\s*'\\w+')*\\)");
	private static final Pattern ROLE_NAME = Pattern.compile("'(\\w+)'");

	private static final String COMPOSED = " has @PreAuthorize through another annotation, which this rule does not read";

	private static JavaClasses classes;

	@BeforeAll
	static void importMainClasses() {
		classes = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe");
	}

	@Test
	void presentation_doesNotDependOnInfrastructure() {
		noClasses().that().resideInAPackage(CORE + ".presentation..")
				.should().dependOnClassesThat().resideInAPackage(CORE + ".infrastructure..")
				.check(classes);
	}

	/**
	 * A method-level {@code @PreAuthorize} replaces the class-level one, it is not combined with it, so a role named only
	 * on the method opens it to callers the class refuses. Names are compared as written, without the role hierarchy.
	 */
	@Test
	void staffControllers_roleExpressions_nameKnownRolesAndMethodsOnlyNarrow() {
		classes().that().areMetaAnnotatedWith(Controller.class).and().resideInAnyPackage(STAFF_MODULES)
				.should(nameKnownRolesAndOnlyNarrowThemOnMethods())
				.check(classes);
	}

	@Test
	void rolesOf_onlyAPlainRoleExpression_isRead() {
		assertThat(rolesOf("hasRole('ADMIN')")).contains(Set.of("ADMIN"));
		assertThat(rolesOf("hasAnyRole('SALE', 'ADMIN')")).contains(Set.of("SALE", "ADMIN"));
		assertThat(rolesOf("permitAll()")).isEmpty();
		assertThat(rolesOf("hasRole('ADMIN') or true")).isEmpty();
		assertThat(rolesOf("!hasRole('ADMIN')")).isEmpty();
	}

	private static ArchCondition<JavaClass> nameKnownRolesAndOnlyNarrowThemOnMethods() {
		return new ArchCondition<>("name only " + new TreeSet<>(STAFF_ROLES)
				+ " in @PreAuthorize, on a method only roles its class names") {
			@Override
			public void check(JavaClass controller, ConditionEvents events) {
				Set<String> ofClass = STAFF_ROLES;
				if (isOnlyMetaAnnotated(controller)) {
					events.add(SimpleConditionEvent.violated(controller, controller.getName() + COMPOSED));
				} else if (controller.isAnnotatedWith(PreAuthorize.class)) {
					ofClass = check(controller.getName(), controller.getAnnotationOfType(PreAuthorize.class), STAFF_ROLES,
							controller, events);
				}
				for (JavaMethod method : controller.getAllMethods()) {
					if (isOnlyMetaAnnotated(method)) {
						events.add(SimpleConditionEvent.violated(controller, method.getFullName() + COMPOSED));
					} else if (method.isAnnotatedWith(PreAuthorize.class)) {
						check(method.getFullName(), method.getAnnotationOfType(PreAuthorize.class), ofClass, controller,
								events);
					}
				}
			}

			/** The roles the annotation names; {@code allowed} again when it has to be fixed first. */
			private Set<String> check(String where, PreAuthorize annotation, Set<String> allowed, JavaClass controller,
					ConditionEvents events) {
				Optional<Set<String>> roles = rolesOf(annotation.value());
				if (roles.isEmpty() || !allowed.containsAll(roles.get())) {
					events.add(SimpleConditionEvent.violated(controller, where + " has @PreAuthorize(\""
							+ annotation.value() + "\"), allowed roles: " + new TreeSet<>(allowed)));
					return allowed;
				}
				return roles.get();
			}
		};
	}

	/** True for an annotation that carries {@code @PreAuthorize} itself: its roles would not be read. */
	private static boolean isOnlyMetaAnnotated(CanBeAnnotated target) {
		return target.isMetaAnnotatedWith(PreAuthorize.class) && !target.isAnnotatedWith(PreAuthorize.class);
	}

	/** The roles of a plain {@code hasRole} or {@code hasAnyRole}; empty for any other expression. */
	static Optional<Set<String>> rolesOf(String expression) {
		if (!ROLE_EXPRESSION.matcher(expression.strip()).matches()) {
			return Optional.empty();
		}
		Set<String> roles = new TreeSet<>();
		Matcher names = ROLE_NAME.matcher(expression);
		while (names.find()) {
			roles.add(names.group(1));
		}
		return Optional.of(roles);
	}
}
